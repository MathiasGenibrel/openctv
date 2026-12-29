package com.openctv.browser.core.webview

import android.os.Process
import android.webkit.CookieManager
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

/**
 * Fabrique unique de la WebView verrouillée. Le [RequestInterceptor] branché sur
 * `shouldInterceptRequest` et la [CosmeticSelectionSource] (règles de masquage) sont fournis par une feature (le bloqueur de pubs).
 */
val webViewModule = module {
    single { LockedWebViewFactory(requestInterceptor = get(), securityExceptions = get(), cosmetics = get(), httpAuthMemory = get()) }
    single {
        HttpAuthMemory(endProcess = {
            // Le moteur n'écrit les cookies que toutes les quelques secondes : les derniers seraient perdus.
            CookieManager.getInstance().flush()
            Process.killProcess(Process.myPid())
        })
    }
    single<WebDataContract> { WebViewDataCleaner(context = androidContext(), dispatchers = get()) }
}
