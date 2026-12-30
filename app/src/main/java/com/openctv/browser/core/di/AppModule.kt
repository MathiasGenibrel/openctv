package com.openctv.browser.core.di

import com.openctv.browser.core.common.DefaultDispatcherProvider
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.database.databaseModule
import com.openctv.browser.core.navigation.PageStores
import com.openctv.browser.core.navmode.NavigationModeContract
import com.openctv.browser.core.network.networkModule
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.securityModule
import com.openctv.browser.core.webview.webViewModule
import com.openctv.browser.core.navmode.navigationModeModule
import com.openctv.browser.core.zoom.PageZoomContract
import com.openctv.browser.core.zoom.zoomModule
import com.openctv.browser.features.adblock.di.adBlockModule
import com.openctv.browser.features.bookmarks.di.bookmarksModule
import com.openctv.browser.features.history.di.historyModule
import com.openctv.browser.features.search.di.searchModule
import com.openctv.browser.features.settings.di.settingsModule
import com.openctv.browser.features.settings.domain.SettingsContract
import org.koin.dsl.module

/** Module racine : les modules des features viendront s'ajouter à `appModules`. */
val appModule = module {
    single<DispatcherProvider> { DefaultDispatcherProvider() }
    // Construire ces contrats lance leur lecture : cette liste est donc aussi celle des préchargements de l'Application.
    single {
        PageStores(
            get<SettingsContract>().settings,
            get<SecurityExceptionsContract>().persisted,
            get<PageZoomContract>().sites,
            get<NavigationModeContract>().elementHosts,
        )
    }
}

val appModules = listOf(
    appModule, networkModule, securityModule, zoomModule, navigationModeModule, webViewModule, adBlockModule, databaseModule, bookmarksModule, historyModule, settingsModule, searchModule,
)
