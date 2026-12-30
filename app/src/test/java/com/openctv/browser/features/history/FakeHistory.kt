package com.openctv.browser.features.history

import com.openctv.browser.core.common.Resource
import com.openctv.browser.features.history.domain.HistoryContract
import com.openctv.browser.features.history.domain.HistoryEntry
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/** Historique en mémoire, réactif comme le vrai repository ; une entrée par url. */
class FakeHistory(vararg urls: String) : HistoryContract {
    val entries = MutableStateFlow(urls.mapIndexed { index, url -> HistoryEntry(index.toLong(), url, "", Instant.EPOCH) })

    /** Non nul : retrait et effacement échouent avec ce message. */
    var failure: String? = null

    /** Non nul : la lecture échoue avec ce message. */
    var readFailure: String? = null

    /** Non nul : l'effacement attend qu'il soit complété (effacement en cours). */
    var clearGate: CompletableDeferred<Unit>? = null

    override fun getEntries(): Flow<Resource<List<HistoryEntry>>> =
        entries.map { list -> readFailure?.let { Resource.Error(it) } ?: Resource.Success(list) }

    override suspend fun remove(id: Long): Resource<Unit> {
        failure?.let { return Resource.Error(it) }
        entries.value = entries.value.filterNot { it.id == id }
        return Resource.Success(Unit)
    }

    override suspend fun clear(): Resource<Unit> {
        clearGate?.await()
        failure?.let { return Resource.Error(it) }
        entries.value = emptyList()
        return Resource.Success(Unit)
    }
}
