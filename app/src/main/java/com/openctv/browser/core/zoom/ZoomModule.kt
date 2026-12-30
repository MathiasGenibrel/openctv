package com.openctv.browser.core.zoom

import android.content.Context
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.storage.DataStoreStringSetStore
import com.openctv.browser.core.storage.localPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private val Context.pageZoomDataStore by localPreferences("page_zoom")

val zoomModule = module {
    single<PageZoomContract> {
        val dispatchers = get<DispatcherProvider>()
        PageZoomImpl(
            store = DataStoreStringSetStore(androidContext().pageZoomDataStore, key = "site_zooms"),
            dispatchers = dispatchers,
            scope = CoroutineScope(SupervisorJob() + dispatchers.default),
        )
    }
}
