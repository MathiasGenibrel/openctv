package com.openctv.browser.core.webview

import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import androidx.webkit.ServiceWorkerClientCompat

/**
 * Requêtes émises par les service workers : elles n'appartiennent à aucune WebView et ne passent pas par
 * [SecureWebViewClient]. Elles sont soumises au même bloqueur ([requestInterceptor]). Appelé sur un thread de fond.
 *
 * Le moteur ne dit pas quelle page un service worker sert. Son site se lit dans le `Referer` (son script, ou la page dont il
 * relaie la requête), sinon la page affichée ([shownPageUrl]) en tient lieu. Un site où l'utilisateur a coupé le bloqueur ne
 * doit jamais être cassé : la requête passe dès qu'il est coupé pour **l'un des deux**, ou qu'aucun n'est connu. En
 * contrepartie, le service worker d'un cadre tiers n'est pas filtré tant qu'un tel site est affiché.
 */
class SecureServiceWorkerClient(
    private val requestInterceptor: RequestInterceptor,
    private val shownPageUrl: () -> String?,
) : ServiceWorkerClientCompat() {

    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val shownPage = shownPageUrl()
        val workerPage = request.referer?.takeIf(WebNavigationPolicy::isUrlAllowed) ?: shownPage ?: return null
        val isDisabledOnShownPage = shownPage != null && requestInterceptor.isDisabledFor(shownPage)
        if (isDisabledOnShownPage) return null
        return requestInterceptor.intercept(request.url.toString(), workerPage, request.isForMainFrame)
    }
}

/** En-tête `Referer` de la requête, ajouté par le moteur avant l'interception ; `null` s'il n'y en a pas. */
internal val WebResourceRequest.referer: String?
    get() = requestHeaders["Referer"]
