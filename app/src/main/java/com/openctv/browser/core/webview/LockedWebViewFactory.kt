package com.openctv.browser.core.webview

import android.annotation.SuppressLint
import android.content.Context
import android.view.ViewGroup
import android.webkit.WebSettings
import android.webkit.WebView
import com.openctv.browser.core.security.SecurityExceptionsContract
import androidx.webkit.ServiceWorkerControllerCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import java.util.concurrent.Executors

/**
 * Seul endroit qui crée et configure une `WebView`. Aucune feature ne touche `WebSettings`.
 * Réglages verrouillés : pas d'accès fichier/contenu, contenu mixte interdit, Safe Browsing si
 * disponible, aucune interface JavaScript exposée aux pages. Erreurs SSL annulées, sauf exception explicite de
 * l'utilisateur (hôte + empreinte) pour la page principale : voir [SecureWebViewClient]. Les service workers, communs au
 * processus et hors de toute WebView, reçoivent les mêmes verrous et le même bloqueur ([lockServiceWorkers]).
 */
class LockedWebViewFactory(
    private val requestInterceptor: RequestInterceptor,
    private val securityExceptions: SecurityExceptionsContract,
    private val cosmetics: CosmeticSelectionSource,
    private val httpAuthMemory: HttpAuthMemory,
) {
    /**
     * Pré-chauffe le moteur, pour que la création de la première WebView ne bloque pas l'écran. Le chargement du fournisseur
     * WebView est en tâche de fond ; environ 150 ms restent sur le thread principal, par tâches de 70 ms au plus (mesuré sur la
     * TCL ; les reporter après la première image de l'accueil n'apportait rien de net). Best-effort : un moteur trop ancien pour
     * `startUpWebView` est ignoré, la première WebView paiera simplement le démarrage. Ne crée ni ne configure aucune WebView.
     */
    fun warmUp(context: Context) {
        val executor = Executors.newSingleThreadExecutor()
        try {
            val config = WebViewStartUpConfig.Builder(executor).build()
            WebViewCompat.startUpWebView(context.applicationContext, config, object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) = executor.shutdown()
                override fun onError(error: WebViewStartupException) = executor.shutdown()
            })
        } catch (_: Exception) {
            executor.shutdown()
        }
    }

    /** Page de la dernière WebView créée : les requêtes d'un service worker n'en désignent aucune. */
    @Volatile
    private var currentPage: RequestPage? = null

    private var areServiceWorkersLocked = false

    /** Client et réglages des service workers : ils valent pour tout le processus, donc posés une fois, avant toute page. */
    private fun lockServiceWorkers() {
        if (areServiceWorkersLocked) return
        areServiceWorkersLocked = true
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)) return
        val controller = ServiceWorkerControllerCompat.getInstance()
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_FILE_ACCESS)) {
            controller.serviceWorkerWebSettings.allowFileAccess = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_CONTENT_ACCESS)) {
            controller.serviceWorkerWebSettings.allowContentAccess = false
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_SHOULD_INTERCEPT_REQUEST)) {
            controller.setServiceWorkerClient(SecureServiceWorkerClient(requestInterceptor) { currentPage?.shownUrl })
        }
    }

    fun create(context: Context, listener: WebPageListener, fullscreenHost: FullscreenHost): PointerAwareWebView {
        lockServiceWorkers()
        return createLocked(context, listener, fullscreenHost)
    }

    // JavaScript est indispensable au web moderne ; le reste est verrouillé ci-dessous.
    @SuppressLint("SetJavaScriptEnabled")
    private fun createLocked(context: Context, listener: WebPageListener, fullscreenHost: FullscreenHost): PointerAwareWebView =
        PointerAwareWebView(context).apply {
            // Hauteur exacte, jamais WRAP_CONTENT : le moteur lit ces layoutParams (pas la mesure) et, en WRAP_CONTENT,
            // force une hauteur de mise en page nulle (`100vh` = 0, `html { height: 100% }` = 0, page agrandie et décalée).
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            // Pas de petit carré bleu (contour de focus Android) sur la page : le curseur virtuel est le repère visuel.
            defaultFocusHighlightEnabled = false
            settings.apply {
                // Sans cela, `requestFocus()` (retour du focus à la page après la barre, le menu ou le plein écran) fait
                // focaliser à Chromium le premier élément de la page (hors mode tactile, `setInitialFocus`) : clavier
                // ouvert sur un champ, page qui défile, contour de focus en (0,0). L'élément focalisé de la page est
                // conservé ; il ne change que par Tab / Maj+Tab (mode éléments), un clic du curseur ou la page elle-même.
                setNeedInitialFocus(false)
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                @Suppress("DEPRECATION")
                allowFileAccessFromFileURLs = false
                @Suppress("DEPRECATION")
                allowUniversalAccessFromFileURLs = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                setGeolocationEnabled(false)
                setSupportMultipleWindows(false)
                javaScriptCanOpenWindowsAutomatically = false
                if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                    WebSettingsCompat.setSafeBrowsingEnabled(this, true)
                }
            }
            // Page non visible (app en arrière-plan) : Android peut reprendre la RAM du moteur de rendu sans tuer l'app.
            // Permis seulement parce que sa mort est gérée (SecureWebViewClient.onRenderProcessGone).
            setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, /* waivedWhenNotVisible = */ true)
            // Un proceed() SSL est retenu par le moteur au-delà de la WebView qui l'a décidé : on repart de zéro pour
            // que toute page affichée malgré un certificat invalide repasse par le garde de cette WebView (badge,
            // exception retirée entre-temps). Cf. PageSecurityGuard.
            clearSslPreferences()
            val page = RequestPage().also { currentPage = it }
            val client = SecureWebViewClient(listener, requestInterceptor, securityExceptions, cosmetics, httpAuthMemory, page)
            webViewClient = client
            onLoadingStopped = client::onLoadingStopped
            // Aucun téléchargement : sans cet écouteur, un lien vers un fichier n'aurait aucun effet visible.
            setDownloadListener { _, _, _, _, _ -> client.onDownloadOffered() }
            webChromeClient = SecureWebChromeClient(listener, fullscreenHost)
        }
}
