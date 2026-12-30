package com.openctv.browser.core.webview

import android.webkit.WebResourceResponse

/**
 * Point d'extension de `shouldInterceptRequest` (thread de fond, une fois par requête) : décision
 * synchrone, sans I/O. `null` laisse passer la requête ; une réponse vide la bloque.
 * Le bloqueur de pubs s'y branche (`features/adblock`).
 */
fun interface RequestInterceptor {
    /** [pageUrl] est l'URL de la page à laquelle la requête appartient (cf. [RequestPage]). */
    fun intercept(requestUrl: String, pageUrl: String?, isMainFrame: Boolean): WebResourceResponse?

    /**
     * La page [pageUrl] mène à [targetUrl], une publicité d'un autre site : la navigation est refusée. Thread principal,
     * une fois par lien suivi.
     */
    fun refusesPopup(targetUrl: String, pageUrl: String): Boolean = false

    /** L'utilisateur a coupé le filtrage pour le site de [pageUrl] (cf. [SecureServiceWorkerClient]). */
    fun isDisabledFor(pageUrl: String): Boolean = false
}
