package com.openctv.browser.core.security

import android.content.Context
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.storage.DataStoreStringSetStore
import com.openctv.browser.core.storage.localPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private val Context.securityDataStore by localPreferences("security")

val securityModule = module {
    single<SecurityExceptionsContract> {
        val dispatchers = get<DispatcherProvider>()
        SecurityExceptionsImpl(
            store = DataStoreStringSetStore(androidContext().securityDataStore, key = "site_exceptions"),
            dispatchers = dispatchers,
            scope = CoroutineScope(SupervisorJob() + dispatchers.default),
        )
    }
}
