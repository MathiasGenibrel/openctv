package com.openctv.browser.core.storage

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/** Stockage en mémoire, relu par chaque nouvelle lecture comme un vrai fichier. */
class FakeStringSetStore(initial: Set<String> = emptySet()) : StringSetStore {
    val stored = MutableStateFlow(initial)

    /** Non nul : l'écriture échoue avec cette erreur. */
    var failure: Exception? = null

    /** Non nul : toute lecture commencée échoue avec cette erreur. */
    var readFailure: Exception? = null

    override val entries: Flow<Set<String>> = flow {
        readFailure?.let { throw it }
        emitAll(stored)
    }

    override suspend fun update(transform: (Set<String>) -> Set<String>) {
        failure?.let { throw it }
        stored.value = transform(stored.value)
    }
}
