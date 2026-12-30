package com.openctv.browser.features.history.data

import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.storage.resourceOf
import com.openctv.browser.features.history.domain.HistoryContract
import com.openctv.browser.features.history.domain.HistoryEntry
import com.openctv.browser.features.history.domain.HistoryPolicy
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Historique Room : toutes les lectures et écritures sortent du thread principal. */
class HistoryImpl(
    private val dao: HistoryDao,
    private val dispatchers: DispatcherProvider,
    private val clock: Clock = Clock.systemUTC(),
) : HistoryContract, PageVisitsContract {

    /**
     * Visites écrites dans l'ordre où le navigateur les signale : pris avant de changer de thread, sinon un titre tardif
     * pourrait dépasser l'adresse qu'il complète et l'ancien titre l'emporter.
     */
    private val visitsInOrder = Mutex()

    override fun getEntries(): Flow<Resource<List<HistoryEntry>>> {
        val entries = dao.observeAll()
            .map<List<HistoryEntryEntity>, Resource<List<HistoryEntry>>> { Resource.Success(it.map(HistoryEntryEntity::toDomain)) }
            .catch { emit(Resource.Error(it.message)) }
            .flowOn(dispatchers.io)
        return flow {
            emit(Resource.Loading)
            // Les entrées trop anciennes partent à l'ouverture de l'écran, pas seulement à la prochaine visite.
            // Un élagage en échec n'empêche pas la lecture (l'erreur éventuelle de lecture vient du flux) ; l'annulation passe.
            write { dao.prune(Instant.now(clock)) }
            emitAll(entries)
        }
    }

    override suspend fun recordVisit(url: String, title: String): Resource<Unit> {
        if (!HistoryPolicy.isRecordable(url)) return Resource.Success(Unit)
        // Non annulable : quitter le navigateur juste après le chargement ne doit pas perdre la visite.
        return withContext(NonCancellable) {
            visitsInOrder.withLock { write { dao.recordVisit(url, title, Instant.now(clock)) } }
        }
    }

    override suspend fun remove(id: Long): Resource<Unit> = write { dao.delete(id) }

    /** Après les visites déjà en attente : aucune ne revient dans l'historique une fois qu'il est effacé. */
    override suspend fun clear(): Resource<Unit> = visitsInOrder.withLock { write { dao.deleteAll() } }

    private suspend fun write(block: suspend () -> Unit): Resource<Unit> =
        withContext(dispatchers.io) { resourceOf(block) }
}
