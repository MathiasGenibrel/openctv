package com.openctv.browser.core.webview

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.openctv.browser.core.security.NoSecurityExceptions
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SiteHost

/**
 * Client de base : navigation limitée à http/https, erreurs de page remontées. Adaptateur Android de
 * [PageSecurityGuard], qui décide :
 * - page principale en HTTP : avertissement au lieu de la page, sauf exception (`shouldOverrideUrlLoading`, et
 *   revérifiée à `onPageStarted` pour les chemins qui n'y passent pas : historique, rechargement, POST) ;
 * - SSL : `cancel()` par défaut ; `proceed()` seulement pour la page principale, avec une exception de
 *   l'utilisateur pour cet hôte et cette empreinte de certificat ([SslErrorPolicy.shouldProceed]) ;
 * - page affichée par un `proceed()` retenu par le moteur : badge maintenu, ou rechargement si l'exception a été retirée.
 *
 * Masquage des bandeaux de cookies (seconde exception à l'interdiction d'`evaluateJavascript`, cf. [CosmeticStyleScript]) :
 * décidé par [CosmeticStyleGate], évalué au premier rendu de la page (`onPageCommitVisible`, sinon `onPageFinished`).
 */
class SecureWebViewClient(
    private val listener: WebPageListener,
    private val requestInterceptor: RequestInterceptor = RequestInterceptor.PassThrough,
    securityExceptions: SecurityExceptionsContract = NoSecurityExceptions,
    cosmetics: CosmeticSelectionSource = CosmeticSelectionSource.None,
) : WebViewClient() {

    private val cosmeticStyle = CosmeticStyleGate(cosmetics)

    /** Écrite sur le thread principal, lue depuis le thread de `shouldInterceptRequest`. */
    @Volatile
    private var currentPageUrl: String? = null

    private val guard = PageSecurityGuard(securityExceptions)

    /** Les événements de la page encore en file après la mort de son moteur sont ignorés : ils la rouvriraient. */
    private var isRendererGone = false

    /** Toujours `true` : `false` laisserait Android fermer toute l'app avec le moteur. L'écran décide de la suite. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        isRendererGone = true
        (view as? PointerAwareWebView)?.onRendererGone()
        listener.onRendererGone()
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val requestUrl = request.url.toString()
        return when (val decision = guard.navigationOf(requestUrl, request.isForMainFrame)) {
            // Seule une navigation réellement suivie (lien, redirection) devient le cadre principal attendu.
            NavigationDecision.Allow -> false.also { onNavigationFollowed(requestUrl, request.isForMainFrame) }
            NavigationDecision.Refuse -> true
            is NavigationDecision.WarnHttp -> true.also { warnInsecureHttp(decision.warningFor(requestUrl)) }
        }
    }

    private fun onNavigationFollowed(url: String, isMainFrame: Boolean) {
        guard.onMainFrameRequest(url, isMainFrame)
        if (isMainFrame) listener.onNavigationRequested(url)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val requestUrl = request.url.toString()
        // `loadUrl` ne passe pas par shouldOverrideUrlLoading : c'est ici qu'on voit la page principale demandée.
        guard.onMainFrameRequest(requestUrl, request.isForMainFrame)
        if (request.isForMainFrame) cosmeticStyle.onMainFrameRequest(requestUrl)
        return requestInterceptor.intercept(requestUrl, currentPageUrl, request.isForMainFrame)
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
        if (isRendererGone) return
        val check = guard.checkShownPage(url) { CertificateDetails.of(view.certificate).fingerprint }
        if (check is ShownPageCheck.HttpNotAllowed) {
            // Arrivée sans décision (historique, POST…) : la page ne va pas plus loin, l'avertissement la remplace.
            cosmeticStyle.onMainFrameBlocked(url)
            view.stopLoading()
            warnInsecureHttp(check.warning)
            return
        }
        currentPageUrl = url
        (view as? PointerAwareWebView)?.onNewPage()
        cosmeticStyle.onPageStarted(url)
        listener.onPageStarted(url)
        onCertificateCheck(view, url, check)
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        if (isRendererGone) return
        listener.onPageCommitVisible(url)
        applyStyle(view, url)
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (isRendererGone) return
        listener.onPageFinished(url)
        applyStyle(view, url)
        // Le certificat de la page n'est pas forcément connu dès onPageStarted : seconde vérification.
        val check = guard.checkShownPage(url) { CertificateDetails.of(view.certificate).fingerprint }
        onCertificateCheck(view, url, check)
    }

    private fun applyStyle(view: WebView, url: String) {
        val script = cosmeticStyle.scriptToApply(url) ?: return
        view.evaluateJavascript(script, null)
    }

    private fun onCertificateCheck(view: WebView, url: String, check: ShownPageCheck) {
        when (check) {
            ShownPageCheck.UnverifiedCertificate -> listener.onUnverifiedCertificateAccepted(url)
            ShownPageCheck.CertificateRevoked -> {
                // L'exception a été retirée : le moteur oublie son proceed() et la page repasse par onReceivedSslError.
                cosmeticStyle.onMainFrameBlocked(url)
                view.stopLoading()
                view.clearSslPreferences()
                view.reload()
            }
            ShownPageCheck.Verified, is ShownPageCheck.HttpNotAllowed -> Unit
        }
    }

    private fun warnInsecureHttp(warning: SecurityWarning.InsecureHttp) {
        listener.onLoadError(WebLoadError(warning.url, LoadErrorCause.Unknown, warning))
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        if (isRendererGone) return
        listener.onUrlChanged(url, view.canGoBack(), view.canGoForward())
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (isRendererGone) return
        if (request.isForMainFrame) {
            cosmeticStyle.onMainFrameBlocked(request.url.toString())
            listener.onLoadError(WebLoadError(request.url.toString(), loadErrorCauseOf(error.errorCode)))
        }
    }

    override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
        // Sous-ressource : toujours annulée, sans même lire le certificat.
        if (!guard.isMainFrameError(error.url)) return handler.cancel()

        // Empreinte du certificat présenté par CETTE connexion (pas celui de la page précédente).
        val certificate = CertificateDetails.of(error.certificate)
        if (guard.onSslError(error.url, certificate.fingerprint)) {
            handler.proceed()
            listener.onUnverifiedCertificateAccepted(error.url)
            return
        }
        handler.cancel()
        cosmeticStyle.onMainFrameBlocked(error.url)
        val warning = SecurityWarning.InvalidCertificate(
            url = error.url,
            host = SiteHost.of(error.url),
            problem = certificateProblemOf(error.primaryError, certificate.validFrom, certificate.validUntil),
            issuedTo = certificate.issuedTo,
            validUntil = certificate.validUntil,
            fingerprint = certificate.fingerprint,
        )
        listener.onLoadError(WebLoadError(error.url, LoadErrorCause.InvalidCertificate, warning))
    }
}
