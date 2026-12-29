package com.openctv.browser.core.navmode

import android.content.Context
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.storage.DataStoreStringSetStore
import com.openctv.browser.core.storage.localPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private val Context.navigationModeDataStore by localPreferences("navigation_mode")

val navigationModeModule = module {
    single<NavigationModeContract> {
        val dispatchers = get<DispatcherProvider>()
        NavigationModeImpl(
            store = DataStoreStringSetStore(androidContext().navigationModeDataStore, key = "element_hosts"),
            dispatchers = dispatchers,
            scope = CoroutineScope(SupervisorJob() + dispatchers.default),
        )
    }
}
