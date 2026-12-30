package com.openctv.browser.core.webview

import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Message
import android.webkit.HttpAuthHandler
import android.webkit.RenderProcessGoneDetail
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SiteHost
import com.openctv.browser.core.security.WebAddress.withoutCredentials
import java.io.ByteArrayInputStream

/**
 * Client de base : navigation limitée à http/https, erreurs de page remontées. Adaptateur Android de
 * [PageSecurityGuard], qui décide :
 * - page principale en HTTP : avertissement au lieu de la page, sauf exception (`shouldOverrideUrlLoading`, et
 *   revérifiée à `onPageStarted` pour les chemins qui n'y passent pas : historique, rechargement, POST) ; ces chemins
 *   sont coupés dès la requête (`shouldInterceptRequest`), avant que rien ne parte en clair ;
 * - SSL : `cancel()` par défaut ; `proceed()` seulement pour la page principale, avec une exception de
 *   l'utilisateur pour cet hôte et cette empreinte de certificat ([SslErrorPolicy.shouldProceed]) ;
 * - page affichée par un `proceed()` retenu par le moteur : badge maintenu, ou rechargement si l'exception a été retirée.
 *
 * Fichier à télécharger ou lien vers une autre application : rien n'est lancé, l'écran le dit ([RefusedContent]). Pop-up
 * publicitaire : la page n'a qu'une fenêtre et serait remplacée, il est donc refusé ([isAdPopup]).
 * Mot de passe HTTP : demandé à l'utilisateur pour l'hôte de la page seulement ([HttpAuthRequest]). Celui qu'un lien porte dans
 * son adresse reste au moteur : l'écran, et tout ce qu'il enregistre, reçoit l'adresse [withoutCredentials].
 *
 * Masquage des bandeaux de cookies (seconde exception à l'interdiction d'`evaluateJavascript`, cf. [CosmeticStyleScript]) :
 * décidé par [CosmeticStyleGate], évalué au premier rendu de la page (`onPageCommitVisible`, sinon `onPageFinished`).
 */
class SecureWebViewClient(
    private val listener: WebPageListener,
    private val requestInterceptor: RequestInterceptor,
    securityExceptions: SecurityExceptionsContract,
    cosmetics: CosmeticSelectionSource,
    private val httpAuthMemory: HttpAuthMemory,
    private val requestPage: RequestPage = RequestPage(),
) : WebViewClient() {

    private val cosmeticStyle = CosmeticStyleGate(cosmetics)

    private val guard = PageSecurityGuard(securityExceptions)

    /** Les événements de la page encore en file après la mort de son moteur sont ignorés : ils la rouvriraient. */
    private var isRendererGone = false

    /** Dernier lien refusé : le moteur annonce ensuite la fin de cette navigation, qui n'est pas celle d'une page. */
    private var refusedUrl: String? = null

    /**
     * La dernière navigation suivie est partie d'un clic : le moteur ne le dit qu'à son départ, et annonce toujours ses
     * redirections sans geste. Un formulaire POST ne passe pas par [shouldOverrideUrlLoading] : son départ est inconnu.
     */
    private var isNavigationFromClick = false

    /** Toujours `true` : `false` laisserait Android fermer toute l'app avec le moteur. L'écran décide de la suite. */
    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        isRendererGone = true
        (view as? PointerAwareWebView)?.onRendererGone()
        listener.onRendererGone()
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val requestUrl = request.url.toString()
        if (isAdPopup(requestUrl, request)) {
            refusedUrl = requestUrl
            // Le moteur a déjà annulé la page demandée avant le pop-up : relancée par l'écran, elle s'annoncera de nouveau.
            requestPage.onNavigationAbandoned()
            listener.onAdPopupRefused(requestUrl)
            return true
        }
        return when (val decision = guard.navigationOf(requestUrl, request.isForMainFrame)) {
            // Seule une navigation réellement suivie (lien, redirection) devient le cadre principal attendu.
            NavigationDecision.Allow -> false.also { if (request.isForMainFrame) onNavigationFollowed(requestUrl, request) }
            NavigationDecision.Refuse -> true.also { if (request.isForMainFrame) onLinkRefused(requestUrl, isFromClick(request)) }
            is NavigationDecision.WarnHttp -> true.also {
                // Redirection vers HTTP : la page HTTPS demandée ne viendra pas non plus.
                requestPage.onNavigationAbandoned()
                warnInsecureHttp(decision.warningFor(requestUrl))
            }
        }
    }

    /**
     * Lien ou `window.open` de la page affichée vers la publicité d'un autre site ([RequestInterceptor.refusesPopup]).
     * Une redirection n'est jamais jugée : elle peut venir d'une adresse saisie ou d'un favori.
     */
    private fun isAdPopup(url: String, request: WebResourceRequest): Boolean {
        val pageUrl = requestPage.shownUrl ?: return false
        val isLeavingPage = request.isForMainFrame && !request.isRedirect
        return isLeavingPage && requestInterceptor.refusesPopup(url, pageUrl)
    }

    private fun onNavigationFollowed(url: String, request: WebResourceRequest) {
        onRequest(url, isMainFrame = true)
        if (!request.isRedirect) isNavigationFromClick = request.hasGesture()
        val shownUrl = withoutCredentials(url)
        if (shownUrl != url) httpAuthMemory.onPasswordGiven()
        listener.onNavigationRequested(shownUrl, request.isRedirect, isNavigationFromClick)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val requestUrl = request.url.toString()
        // `loadUrl` ne passe pas par shouldOverrideUrlLoading : c'est ici qu'on voit la page principale demandée.
        onRequest(requestUrl, request.isForMainFrame)
        if (request.isForMainFrame) {
            cosmeticStyle.onMainFrameRequest(requestUrl)
            if (request.method == FORM_METHOD) view.post { if (!isRendererGone) listener.onFormSent() }
            // Formulaire POST, historique, rechargement : sans cette réponse vide, la requête partirait en clair avant
            // l'avertissement affiché par onPageStarted.
            val isInsecurePage = guard.navigationOf(requestUrl, isMainFrame = true) is NavigationDecision.WarnHttp
            if (isInsecurePage) return emptyPage()
        }
        return requestInterceptor.intercept(requestUrl, requestPage.pageOf(request.referer), request.isForMainFrame)
    }

    private fun onRequest(url: String, isMainFrame: Boolean) {
        guard.onMainFrameRequest(url, isMainFrame)
        if (isMainFrame) requestPage.onMainFrameRequest(url)
    }

    private fun isFromClick(request: WebResourceRequest): Boolean {
        val isRedirectOfClick = request.isRedirect && isNavigationFromClick
        return request.hasGesture() || isRedirectOfClick
    }

    private fun onLinkRefused(url: String, hasGesture: Boolean) {
        refusedUrl = url
        requestPage.onNavigationAbandoned()
        listener.onContentRefused(RefusedContent.Link, hasGesture)
    }

    /**
     * La page demandée est un fichier (PDF, archive…) : rien n'est téléchargé, hors MVP. Le moteur n'envoie aucun autre
     * événement pour cette navigation, et ne dit pas si elle vient d'un clic.
     */
    fun onDownloadOffered() {
        if (isRendererGone) return
        requestPage.onNavigationAbandoned()
        listener.onContentRefused(RefusedContent.File, hasGesture = true)
    }

    /**
     * Chargement arrêté (mot de passe refusé, Arrêter, Retour) : la page demandée ne viendra pas. Retenue, elle ferait passer
     * une image protégée de son hôte pour cette page, et la question du mot de passe reviendrait sans fin.
     */
    fun onLoadingStopped() = requestPage.onNavigationAbandoned()

    /** Actualiser une page issue d'un formulaire l'enverrait une seconde fois : toujours refusé, et l'écran le dit. */
    override fun onFormResubmission(view: WebView, dontResend: Message, resend: Message) {
        dontResend.sendToTarget()
        if (!isRendererGone) listener.onFormResubmissionRefused()
    }

    /** Page signalée par Safe Browsing : l'écran d'alerte du moteur, sans sa proposition d'envoyer un rapport à Google. */
    override fun onSafeBrowsingHit(view: WebView, request: WebResourceRequest, threatType: Int, callback: SafeBrowsingResponse) {
        callback.showInterstitial(/* allowReporting = */ false)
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
        refusedUrl = null
        requestPage.onPageStarted(url)
        (view as? PointerAwareWebView)?.onNewPage()
        cosmeticStyle.onPageStarted(url)
        listener.onPageStarted(withoutCredentials(url))
        onCertificateCheck(view, url, check)
    }

    override fun onPageCommitVisible(view: WebView, url: String) {
        if (isRendererGone) return
        reportTitle(view, url)
        listener.onPageCommitVisible(withoutCredentials(url))
        applyStyle(view, url)
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (isRendererGone) return
        if (url == refusedUrl) return
        reportTitle(view, url)
        listener.onPageFinished(withoutCredentials(url))
        applyStyle(view, url)
        // Le certificat de la page n'est pas forcément connu dès onPageStarted : seconde vérification.
        val check = guard.checkShownPage(url) { CertificateDetails.of(view.certificate).fingerprint }
        onCertificateCheck(view, url, check)
    }

    /**
     * Le moteur n'annonce un titre que s'il change (`onReceivedTitle`) : rien après Actualiser, ni après Précédent vers une
     * page de même titre. Il est donc relu, si la vue montre encore [url] et pas déjà la page suivante.
     */
    private fun reportTitle(view: WebView, url: String) {
        val isStillShown = view.url == url
        if (isStillShown) view.title?.let(listener::onTitleChanged)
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
        val url = withoutCredentials(warning.url)
        listener.onLoadError(WebLoadError(url, LoadErrorCause.Unknown, warning.copy(url = url)))
    }

    override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
        if (isRendererGone) return
        listener.onUrlChanged(withoutCredentials(url), view.canGoBack(), view.canGoForward())
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (isRendererGone) return
        if (request.isForMainFrame) {
            cosmeticStyle.onMainFrameBlocked(request.url.toString())
            listener.onLoadError(WebLoadError(withoutCredentials(request.url.toString()), loadErrorCauseOf(error.errorCode)))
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
        requestPage.onNavigationAbandoned()
        cosmeticStyle.onMainFrameBlocked(error.url)
        val url = withoutCredentials(error.url)
        val warning = SecurityWarning.InvalidCertificate(
            url = url,
            host = SiteHost.of(error.url),
            problem = certificateProblemOf(error.primaryError, certificate.validFrom, certificate.validUntil),
            issuedTo = certificate.issuedTo,
            validUntil = certificate.validUntil,
            fingerprint = certificate.fingerprint,
        )
        listener.onLoadError(WebLoadError(url, LoadErrorCause.InvalidCertificate, warning))
    }

    /**
     * Box, NAS, intranet. Une ressource d'un autre hôte que la page est annulée sans question : rien à l'écran ne dirait à qui
     * part le mot de passe. Annuler celui de la page arrête aussi son chargement, sinon le moteur afficherait la réponse 401.
     */
    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String?, realm: String?) {
        val page = requestPage.pageAskingPassword(host).takeUnless { isRendererGone } ?: return handler.cancel()
        val request = HttpAuthRequest(
            host = page.host,
            realm = realm.orEmpty(),
            isForPage = page.isAwaited,
            isInClear = page.url.trim().startsWith("http://", ignoreCase = true),
            isRetry = !handler.useHttpAuthUsernamePassword(),
            onProceed = { user, password ->
                httpAuthMemory.onPasswordGiven()
                handler.proceed(user, password)
            },
            onCancel = { stopsPage ->
                if (stopsPage && !isRendererGone) view.stopLoading()
                handler.cancel()
            },
        )
        listener.onHttpAuthRequested(request)
    }

    private fun emptyPage() = WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(ByteArray(0)))

    private companion object {
        const val FORM_METHOD = "POST"
    }
}
