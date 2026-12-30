package com.openctv.browser.core.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Ensemble de chaînes mémorisé sur la TV : hôtes, ou entrées dans la forme de leur codec (`SiteZoomCodec`…). */
interface StringSetStore {
    /** Émet l'ensemble stocké, puis à chaque changement. */
    val entries: Flow<Set<String>>

    /** Applique [transform] à l'ensemble stocké de façon atomique. */
    suspend fun update(transform: (Set<String>) -> Set<String>)
}

/** [key] est le nom de la préférence sur les TV installées : ne jamais le renommer. */
class DataStoreStringSetStore(private val dataStore: DataStore<Preferences>, key: String) : StringSetStore {
    private val preference = stringSetPreferencesKey(key)

    override val entries: Flow<Set<String>> = dataStore.data.map { it[preference].orEmpty() }

    override suspend fun update(transform: (Set<String>) -> Set<String>) {
        dataStore.edit { it[preference] = transform(it[preference].orEmpty()) }
    }
}
