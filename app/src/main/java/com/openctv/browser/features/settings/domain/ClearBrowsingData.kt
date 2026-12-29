package com.openctv.browser.features.settings.domain

import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.webview.SiteDataErasure
import com.openctv.browser.core.webview.WebDataContract
import com.openctv.browser.features.history.domain.HistoryContract
import com.openctv.browser.features.search.domain.RecentSearchesContract
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext

/** Une catégorie de données de navigation, effaçable séparément. */
enum class ClearDataStep { History, RecentSearches, SiteData, Cache }

/** Catégories cochées dans le panneau « Effacer les données » : toutes, tant que l'utilisateur n'en décoche pas. */
data class ClearDataSelection(val steps: Set<ClearDataStep> = ClearDataStep.entries.toSet()) {
    /** Rien de coché : il n'y a rien à effacer, le bouton est inactif. */
    val isEmpty: Boolean get() = steps.isEmpty()

    operator fun contains(step: ClearDataStep): Boolean = step in steps

    fun toggled(step: ClearDataStep): ClearDataSelection =
        copy(steps = if (step in steps) steps - step else steps + step)
}

/**
 * Catégories dont l'effacement a échoué (celles qui ont réussi sont bel et bien effacées). [areServiceWorkersKept] : les
 * données de sites sont effacées, sauf les service workers, que le moteur de cette TV ne sait pas effacer.
 */
data class ClearDataResult(val failed: Set<ClearDataStep>, val areServiceWorkersKept: Boolean = false) {
    val isSuccess: Boolean get() = failed.isEmpty() && !areServiceWorkersKept
}

/** Nombre d'éléments des catégories qui se comptent, `null` tant que (ou si) la catégorie n'est pas lisible. */
data class ClearDataCounts(val history: Int? = null, val recentSearches: Int? = null)

/**
 * Efface les données de navigation choisies. Chaque catégorie est indépendante : l'échec de l'une n'empêche pas les
 * autres, et le résultat dit lesquelles ont échoué.
 *
 * Ne touche jamais aux favoris, aux réglages ni aux choix par site (exceptions de sécurité, zooms, mode éléments, bloqueur
 * coupé) : aucun de ces contrats n'est connu d'ici. Ils gardent le nom des sites concernés, et l'écran le dit. Seule exception voulue : la dernière page mémorisée (« Reprendre la dernière page ») fait partie
 * de l'historique, elle est oubliée avec lui.
 *
 * Un effacement lancé va jusqu'au bout, même si l'écran qui l'a demandé est quitté entre-temps : l'utilisateur qui a
 * vu « Effacer » partir ne doit pas garder des cookies parce qu'il a appuyé sur Retour trop tôt.
 */
class ClearBrowsingData(
    private val history: HistoryContract,
    private val recentSearches: RecentSearchesContract,
    private val settings: SettingsContract,
    private val webData: WebDataContract,
) {
    /** Ce que contient chaque catégorie, mis à jour à chaque modification (et donc à 0 après un effacement). */
    val counts: Flow<ClearDataCounts> = combine(history.getEntries(), recentSearches.getRecents()) { entries, recents ->
        ClearDataCounts(
            history = (entries as? Resource.Success)?.data?.size,
            recentSearches = (recents as? Resource.Success)?.data?.size,
        )
    }

    suspend operator fun invoke(selection: ClearDataSelection): ClearDataResult = withContext(NonCancellable) {
        val results = ClearDataStep.entries.filter { it in selection }.associateWith { run(it) }
        val siteData = results[ClearDataStep.SiteData] as? Resource.Success
        ClearDataResult(
            failed = results.filterValues { it is Resource.Error }.keys,
            areServiceWorkersKept = siteData?.data == SiteDataErasure.ServiceWorkersKept,
        )
    }

    private suspend fun run(step: ClearDataStep): Resource<*> = when (step) {
        ClearDataStep.History -> clearHistory()
        ClearDataStep.RecentSearches -> recentSearches.clear()
        ClearDataStep.SiteData -> webData.clearSiteData()
        ClearDataStep.Cache -> webData.clearCache()
    }

    /**
     * Pages visitées et dernière page mémorisée : seule règle pour effacer l'historique, aussi appelée par « Tout effacer »
     * de l'écran Historique. Les deux effacements sont tentés, même si le premier échoue : une URL oubliée sans historique
     * vaut mieux que l'inverse.
     */
    suspend fun clearHistory(): Resource<Unit> = withContext(NonCancellable) {
        val entries = history.clear()
        val lastPage = settings.clearLastPage()
        if (entries is Resource.Error) entries else lastPage
    }
}
