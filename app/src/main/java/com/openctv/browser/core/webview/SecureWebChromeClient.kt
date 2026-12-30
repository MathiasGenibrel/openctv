package com.openctv.browser.core.webview

import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView

/**
 * Client de base : progression, plein écran vidéo délégué à la vue ; permissions et géolocalisation des pages refusées, sauf la
 * vidéo protégée, dont l'écran décide ([PagePermissionPolicy]).
 */
class SecureWebChromeClient(
    private val listener: WebPageListener,
    private val fullscreenHost: FullscreenHost,
) : WebChromeClient() {

    /** Demandes sans réponse : le moteur retire les siennes en désignant le même objet. */
    private val awaited = mutableMapOf<PermissionRequest, ProtectedMediaRequest>()

    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
        fullscreenHost.onShow(view, callback)
    }

    override fun onHideCustomView() {
        fullscreenHost.onHide()
    }

    /**
     * L'annonce arrive par une file d'attente, [WebView.getProgress] dit ce qu'il en est maintenant, et l'emporte dans deux cas :
     * - 100, plus rien ne charge : une navigation arrêtée sans page (Arrêter, téléchargement) finit parfois sur « 10 % » ;
     * - 10, une navigation attend le serveur : un 100 % en retard est celui de la précédente, pas la fin de celle-ci.
     */
    override fun onProgressChanged(view: WebView, newProgress: Int) {
        val isRendererGone = (view as? PointerAwareWebView)?.isRendererGone == true
        if (isRendererGone) return
        val current = view.progress
        val isCurrentDecisive = current >= FULL_PROGRESS || current == AWAITING_SERVER_PROGRESS
        listener.onProgressChanged(if (isCurrentDecisive) current else newProgress)
    }

    override fun onReceivedTitle(view: WebView, title: String?) {
        title?.let(listener::onTitleChanged)
    }

    override fun onPermissionRequest(request: PermissionRequest) {
        if (!PagePermissionPolicy.canAskUser(request.resources.toList())) return request.deny()
        val asked = ProtectedMediaRequest(request.origin.toString()) { isGranted ->
            awaited -= request
            // La ressource est nommée, jamais recopiée de la demande : rien d'autre ne peut être accordé.
            if (isGranted) request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)) else request.deny()
        }
        awaited[request] = asked
        listener.onProtectedMediaRequested(asked)
    }

    /** Page quittée ou demande abandonnée : le moteur n'attend plus de réponse, la question se retire de l'écran. */
    override fun onPermissionRequestCanceled(request: PermissionRequest) {
        val asked = awaited.remove(request) ?: return
        asked.withdraw()
        listener.onProtectedMediaWithdrawn(asked)
    }

    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
        callback.invoke(origin, false, false)
    }

    private companion object {
        const val FULL_PROGRESS = 100

        /** Valeur fixe de Chromium (`kInitialLoadProgress`) tant qu'une navigation principale n'est pas validée. */
        const val AWAITING_SERVER_PROGRESS = 10
    }
}
