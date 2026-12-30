package com.openctv.browser.features.adblock.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.openctv.browser.core.storage.DataStoreStringSetStore
import kotlinx.coroutines.flow.Flow

/** Stockage persistant des sites où le blocage est désactivé : source de vérité du moteur. */
interface DisabledSitesStore {
    val sites: Flow<Set<String>>
    suspend fun update(transform: (Set<String>) -> Set<String>)
}

class DataStoreDisabledSitesStore(dataStore: DataStore<Preferences>) : DisabledSitesStore {
    private val store = DataStoreStringSetStore(dataStore, key = "disabled_sites")

    override val sites: Flow<Set<String>> = store.entries

    override suspend fun update(transform: (Set<String>) -> Set<String>) = store.update(transform)
}
