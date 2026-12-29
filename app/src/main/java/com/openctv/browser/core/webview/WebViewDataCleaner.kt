package com.openctv.browser.core.webview

import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Efface les données du moteur WebView. Tout se passe sur le thread principal (les API WebView l'exigent).
 *
 * Cookies, [WebStorage] et la base d'authentification HTTP sont des singletons du processus : aucune WebView n'est
 * nécessaire. Le cache HTTP, lui, n'est atteignable que par une instance : le cache de Chromium est partagé par toutes
 * les WebView du processus, donc une instance temporaire, sans page ni réglage, le vide aussi pour la WebView vivante,
 * puis est détruite aussitôt. Elle ne charge rien et n'est jamais affichée.
 *
 * Seul `WebStorageCompat.deleteBrowsingData` efface les service workers et leur Cache Storage, et dit quand c'est fini : il
 * efface d'un bloc cookies, stockage web et cache HTTP. Sans lui (moteur ancien), `WebStorage.deleteAllData` ne vise que
 * localStorage, IndexedDB et les fichiers : le résultat le dit ([SiteDataErasure.ServiceWorkersKept]).
 *
 * Les données de formulaire (`WebViewDatabase.clearFormData`) ne sont pas appelées : sans effet depuis l'API 26, le
 * moteur ne les stocke plus.
 */
class WebViewDataCleaner(
    private val context: Context,
    private val dispatchers: DispatcherProvider,
) : WebDataContract {

    override suspend fun clearSiteData(): Resource<SiteDataErasure> = onMain {
        WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA)) {
            suspendCancellableCoroutine { continuation ->
                WebStorageCompat.deleteBrowsingData(WebStorage.getInstance()) { continuation.resume(Unit) }
            }
            CookieManager.getInstance().flush()
            SiteDataErasure.Complete
        } else {
            clearSiteDataOnOldEngine()
            SiteDataErasure.ServiceWorkersKept
        }
    }

    private suspend fun clearSiteDataOnOldEngine() {
        val cookies = CookieManager.getInstance()
        suspendCancellableCoroutine { continuation ->
            cookies.removeAllCookies { continuation.resume(Unit) }
        }
        cookies.flush()
        WebStorage.getInstance().deleteAllData()
        clearHttpCache()
    }

    override suspend fun clearCache(): Resource<Unit> = onMain { clearHttpCache() }

    private fun clearHttpCache() {
        val webView = WebView(context)
        try {
            webView.clearCache(true)
        } finally {
            webView.destroy()
        }
    }

    private suspend fun <T> onMain(block: suspend () -> T): Resource<T> =
        withContext(dispatchers.main) {
            try {
                Resource.Success(block())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Resource.Error(e.message)
            }
        }
}
