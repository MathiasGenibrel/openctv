package com.openctv.browser.features.adblock.data

import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.storage.asResource
import com.openctv.browser.features.adblock.domain.AdBlockContract
import com.openctv.browser.features.adblock.domain.AdBlockEngine
import com.openctv.browser.features.adblock.domain.BlockedRequestCounter
import com.openctv.browser.features.adblock.domain.FilterListsState
import com.openctv.browser.features.adblock.domain.HostUtils
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Orchestre le bloqueur : cache -> moteur au démarrage, mise à jour réseau des listes périmées quand l'application est
 * au premier plan, sites désactivés (stockage -> moteur). Tout se passe hors du thread principal ; [scope] vit autant
 * que l'application. Sans liste, le moteur ne bloque rien.
 */
class AdBlockImpl(
    private val engine: AdBlockEngine,
    private val fetcher: FilterListFetcher,
    private val cache: FilterListCache,
    private val sitesStore: DisabledSitesStore,
    private val counter: BlockedRequestCounter,
    private val dispatchers: DispatcherProvider,
    private val scope: CoroutineScope,
    private val clock: Clock,
    private val maxAge: Duration = DefaultMaxAge,
) : AdBlockContract {

    private val _filterLists = MutableStateFlow(FilterListsState())
    override val filterLists: StateFlow<FilterListsState> = _filterLists.asStateFlow()

    private val isStarted = AtomicBoolean(false)
    private val refreshLock = Mutex()
    private val cacheLoaded = CompletableDeferred<Unit>()

    /** Sites désactivés que le moteur applique ; `null` tant qu'ils n'ont pas pu être lus. */
    private val appliedSites = MutableStateFlow<Set<String>?>(null)

    /** Listes installées dans le moteur : une liste absente du cache, vide ou illisible n'y est pas, quelle que soit sa date. */
    private val activeLists: MutableSet<FilterListId> = ConcurrentHashMap.newKeySet()

    @Volatile
    private var lastFailure: Instant? = null

    override fun start() {
        if (!isStarted.compareAndSet(false, true)) return
        scope.launch(dispatchers.io) {
            // Lecture en échec : elle est retentée, et le moteur garde les sites déjà connus en attendant.
            sitesStore.sites.asResource().collect { if (it is Resource.Success) applyToEngine(it.data) }
        }
        scope.launch(dispatchers.io) {
            // Sous le verrou des mises à jour : un cache lu avant un téléchargement concurrent
            // n'écrase jamais, dans le moteur, la liste plus récente installée entre-temps.
            refreshLock.withLock { loadCache() }
            cacheLoaded.complete(Unit)
        }
    }

    private fun applyToEngine(disabledSites: Set<String>) {
        engine.updateDisabledSites(disabledSites)
        appliedSites.value = disabledSites
    }

    override val areCachedListsLoaded: Boolean get() = cacheLoaded.isCompleted

    override suspend fun awaitCachedLists() {
        withTimeoutOrNull(CacheWait.toMillis()) { cacheLoaded.await() }
    }

    override suspend fun refreshIfStale(): Unit = withContext(dispatchers.io) {
        cacheLoaded.await()
        delay(pauseAfterLastFailure().toMillis())
        val retries = RetryPauses.iterator()
        while (!refreshStaleLists() && retries.hasNext()) delay(retries.next().toMillis())
    }

    override suspend fun refreshNow(): Resource<Unit> = withContext(dispatchers.io) {
        val isAlreadyRunning = !refreshLock.tryLock()
        if (isAlreadyRunning) return@withContext Resource.Loading
        try {
            download(FilterListId.entries)
        } finally {
            refreshLock.unlock()
        }
    }

    override fun isEnabledForSite(site: String): Flow<Boolean> {
        val key = HostUtils.siteKeyOf(site) ?: return flowOf(true)
        return sitesStore.sites.asResource()
            .map { disabled -> disabled !is Resource.Success || !HostUtils.isCoveredBy(key, disabled.data) }
    }

    override suspend fun setEnabledForSite(site: String, isEnabled: Boolean): Resource<Unit> {
        val key = HostUtils.siteKeyOf(site) ?: return Resource.Error("Site invalide")
        return withContext(dispatchers.io) {
            try {
                // Remis en route : le domaine parent coupé (`arte.tv` pour `www.arte.tv`) le garderait désactivé.
                sitesStore.update { disabled ->
                    if (isEnabled) disabled.filterNot { HostUtils.isCoveredBy(key, setOf(it)) }.toSet() else disabled + key
                }
                awaitApplied(key, isEnabled)
                Resource.Success(Unit)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Resource.Error(e.message)
            }
        }
    }

    /** Le stockage prévient le moteur de son côté : sans cette attente, une page rechargée garderait l'ancien réglage. */
    private suspend fun awaitApplied(key: String, isEnabled: Boolean) {
        withTimeoutOrNull(EngineWait.toMillis()) {
            appliedSites.first { sites -> sites != null && HostUtils.isCoveredBy(key, sites) != isEnabled }
        }
    }

    override fun blockedCount(site: String): Flow<Int> = counter.observe(site)

    /** Listes compilées en parallèle : presque tout est du calcul, et la page de démarrage attend la dernière. */
    private suspend fun loadCache() {
        coroutineScope {
            for (list in FilterListId.entries) launch { loadCache(list) }
        }
        publishLastUpdated()
    }

    private fun loadCache(list: FilterListId) {
        try {
            val compiled = cache.readLines(list) { compile(list, it) } ?: return
            if (!compiled.isEmpty) activate(list, compiled)
        } catch (e: Exception) {
            // Cache illisible : comme s'il n'y en avait pas, isStale() le fait télécharger à nouveau.
        }
    }

    private fun activate(list: FilterListId, compiled: Compiled) {
        compiled.install()
        activeLists += list
    }

    /** La date affichée est celle de la liste active la plus ancienne : elle ne promet rien de plus que la moins à jour. */
    private fun publishLastUpdated() {
        val oldest = activeLists.mapNotNull(cache::lastUpdated).minOrNull()
        _filterLists.update { it.copy(lastUpdated = oldest) }
    }

    private fun isStale(list: FilterListId): Boolean {
        if (list !in activeLists) return true
        val lastUpdated = cache.lastUpdated(list) ?: return true
        return Duration.between(lastUpdated, clock.instant()) > maxAge
    }

    /**
     * Ce qu'il reste à attendre depuis le dernier échec : quitter et rouvrir l'application ne relance pas le serveur à
     * chaque fois. Bornée si l'horloge a changé entre-temps (TV mise à l'heure au retour du réseau).
     */
    private fun pauseAfterLastFailure(): Duration {
        val failedAt = lastFailure ?: return Duration.ZERO
        val shortest = RetryPauses.first()
        return shortest.minus(Duration.between(failedAt, clock.instant())).coerceIn(Duration.ZERO, shortest)
    }

    /** `true` s'il ne reste aucune liste périmée. */
    private suspend fun refreshStaleLists(): Boolean = refreshLock.withLock {
        val stale = FilterListId.entries.filter(::isStale)
        stale.isEmpty() || download(stale) is Resource.Success
    }

    /** Télécharge chaque liste indépendamment : l'échec de l'une n'empêche pas la mise à jour de l'autre. */
    private fun download(lists: List<FilterListId>): Resource<Unit> {
        _filterLists.update { it.copy(isUpdating = true, error = null) }
        var message: String? = null
        try {
            message = lists.mapNotNull(::download).firstOrNull()
            publishLastUpdated()
        } finally {
            _filterLists.update { it.copy(isUpdating = false, error = message) }
        }
        if (message == null) return Resource.Success(Unit)
        lastFailure = clock.instant()
        return Resource.Error(message)
    }

    /**
     * L'ancienne liste (cache + moteur) n'est remplacée que si la nouvelle est téléchargée et non vide.
     * Renvoie le message d'erreur, `null` si la liste est à jour.
     */
    private fun download(list: FilterListId): String? {
        var staged: FilterListCache.StagedList? = null
        return try {
            staged = cache.stage(list, fetcher.fetch(list))
            val compiled = staged.readLines { compile(list, it) }
            check(!compiled.isEmpty) { "Liste de filtres vide" }
            staged.commit()
            activate(list, compiled)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        } finally {
            staged?.discard()
        }
    }

    /** Liste compilée hors du moteur : [install] ne la pousse qu'une fois validée et mise en cache. */
    private class Compiled(val isEmpty: Boolean, val install: () -> Unit)

    private fun compile(list: FilterListId, lines: Sequence<String>): Compiled = when (list) {
        FilterListId.EasyList -> FilterListParser.parse(lines).let { filters ->
            Compiled(filters.isEmpty) { engine.updateFilters(filters) }
        }
        FilterListId.EasyListCookie -> CookieListParser.parse(lines).let { cookies ->
            Compiled(cookies.isEmpty) { engine.updateCookieFilters(cookies.network, cookies.cosmetic) }
        }
    }

    companion object {
        val DefaultMaxAge: Duration = Duration.ofDays(4)

        /** Attente maximale d'une page ouverte au démarrage : au-delà, mieux vaut l'ouvrir sans filtres que retarder l'écran. */
        private val CacheWait: Duration = Duration.ofMillis(300)

        /** Attente maximale du moteur après un choix enregistré : elle ne sert que si le stockage devient illisible. */
        private val EngineWait: Duration = Duration.ofSeconds(2)

        /**
         * Pauses entre deux essais après un échec (réseau pas encore prêt à l'allumage de la TV, serveur en panne), puis
         * plus rien jusqu'au prochain retour au premier plan.
         */
        private val RetryPauses = listOf(Duration.ofSeconds(30), Duration.ofMinutes(2), Duration.ofMinutes(10))
    }
}
