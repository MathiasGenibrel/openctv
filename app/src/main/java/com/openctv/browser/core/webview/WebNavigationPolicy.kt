package com.openctv.browser.core.webview

import android.webkit.PermissionRequest
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.security.SiteHost

/** Règles de sécurité de navigation, pures (sans Android) pour être testées en JUnit. */
object WebNavigationPolicy {
    private val AllowedPrefixes = listOf("http://", "https://")
    private val InPagePrefixes = listOf("blob:", "data:")

    /** Seuls `http` et `https` sont chargés : `intent:`, `market:`, `file:`, `javascript:`… sont refusés. */
    fun isUrlAllowed(url: String?): Boolean {
        val candidate = url?.trim().orEmpty()
        return AllowedPrefixes.any { candidate.startsWith(it, ignoreCase = true) }
    }

    /**
     * Sort d'une navigation. Une page principale en HTTP n'est affichée que si son hôte fait l'objet d'une exception
     * ([isHttpAllowed]) ; sinon un avertissement la remplace. Les sous-ressources et cadres HTTP ne sont pas
     * concernés (le contenu mixte reste bloqué sur les pages HTTPS par la fabrique de la WebView).
     *
     * Un cadre peut aussi afficher un contenu `blob:` ou `data:`, fabriqué par la page elle-même (lecteur, aperçu) : il ne
     * lance aucune application et n'a pas plus de droits que la page. Jamais la page principale.
     */
    fun navigationOf(url: String?, isMainFrame: Boolean, isHttpAllowed: (String) -> Boolean): NavigationDecision {
        val isInPageFrame = !isMainFrame && isInPageContent(url)
        if (isInPageFrame) return NavigationDecision.Allow
        if (!isUrlAllowed(url)) return NavigationDecision.Refuse
        val isInsecureMainFrame = isMainFrame && url.orEmpty().trim().startsWith("http://", ignoreCase = true)
        if (!isInsecureMainFrame) return NavigationDecision.Allow
        val host = SiteHost.of(url)
        val isAllowed = host != null && isHttpAllowed(host)
        return if (isAllowed) NavigationDecision.Allow else NavigationDecision.WarnHttp(host)
    }

    private fun isInPageContent(url: String?): Boolean =
        InPagePrefixes.any { url.orEmpty().trim().startsWith(it, ignoreCase = true) }

    /** [navigationOf] avec les exceptions HTTP accordées par l'utilisateur (session ou mémorisées). */
    fun navigationOf(url: String?, isMainFrame: Boolean, exceptions: SecurityExceptionsContract): NavigationDecision =
        navigationOf(url, isMainFrame) { host -> exceptions.isAllowed(SiteException.Http(host)) }
}

/** Décision pour une navigation (cf. [WebNavigationPolicy.navigationOf]). */
sealed interface NavigationDecision {
    data object Allow : NavigationDecision
    data object Refuse : NavigationDecision

    /** Page principale en HTTP, sans exception : l'avertissement s'affiche à la place. [host] : voir [SiteHost]. */
    data class WarnHttp(val host: String?) : NavigationDecision {
        /** Avertissement affiché à la place de la page [url]. */
        fun warningFor(url: String) = SecurityWarning.InsecureHttp(url, host)
    }
}

/**
 * Erreurs SSL : annulées par défaut. Seule la page principale peut être affichée malgré un certificat invalide,
 * et uniquement si l'utilisateur a accordé une exception pour cet hôte **et** cette empreinte de certificat.
 */
object SslErrorPolicy {
    /**
     * `proceed()` uniquement si l'erreur concerne la page principale ([isMainFrameError]) et que
     * (hôte de [errorUrl], [fingerprint]) fait l'objet d'une exception ([isAllowed]). Sous-ressources, empreinte
     * illisible, hôte illisible : toujours annulé.
     */
    fun shouldProceed(
        isMainFrameError: Boolean,
        errorUrl: String?,
        fingerprint: String?,
        isAllowed: (SiteException) -> Boolean,
    ): Boolean {
        if (!isMainFrameError) return false
        val host = SiteHost.of(errorUrl) ?: return false
        val knownFingerprint = fingerprint ?: return false
        return isAllowed(SiteException.Certificate(host, knownFingerprint))
    }

    /**
     * Une erreur SSL ne casse la page que si elle concerne le document principal, pas une sous-ressource.
     * [mainFrameUrl] est la dernière URL demandée pour le cadre principal (cf. [MainFrameTracker]) : la
     * comparaison tolère `/` final, fragment et casse du schéma/hôte (`loadUrl("https://a.org")` demande
     * `https://a.org/`).
     */
    fun isMainFrameError(errorUrl: String?, mainFrameUrl: String?): Boolean =
        errorUrl != null && mainFrameUrl != null && comparable(errorUrl) == comparable(mainFrameUrl)

    private fun comparable(url: String): String {
        val withoutFragment = url.trim().substringBefore('#')
        val schemeEnd = withoutFragment.indexOf("://")
        if (schemeEnd < 0) return withoutFragment
        val pathStart = withoutFragment.indexOf('/', schemeEnd + 3).takeIf { it >= 0 } ?: withoutFragment.length
        val origin = withoutFragment.substring(0, pathStart).lowercase()
        return origin + withoutFragment.substring(pathStart).trimEnd('/')
    }
}

/**
 * Mémorise l'URL du cadre principal dès qu'elle est demandée (`loadUrl`, lien suivi, redirection), avant
 * `onPageStarted` qui n'a pas forcément eu lieu quand l'erreur SSL arrive. Écrite depuis le thread de
 * `shouldInterceptRequest` et le thread principal, lue sur le thread principal : champ `@Volatile`.
 */
class MainFrameTracker {
    @Volatile
    var requestedUrl: String? = null
        private set

    fun onRequest(url: String, isMainFrame: Boolean) {
        if (isMainFrame) requestedUrl = url
    }

    fun isMainFrameError(errorUrl: String?): Boolean = SslErrorPolicy.isMainFrameError(errorUrl, requestedUrl)
}

/** Permissions demandées par les pages : caméra, micro, MIDI et tout ce qu'on ne connaît pas sont toujours refusés. */
object PagePermissionPolicy {
    /**
     * Seule permission accordable, et seulement après la question posée à l'utilisateur : la vidéo protégée (DRM), demandée
     * seule. Android ne sait pas accorder une partie d'une demande (`PermissionRequest.grant`) : demandée avec la caméra ou
     * le micro, elle est refusée avec eux, sans question dont la réponse ne changerait rien.
     */
    fun canAskUser(resources: List<String>): Boolean =
        resources.isNotEmpty() && resources.all { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
}

/** Cause d'un échec de la page principale. */
enum class LoadErrorCause {
    Unreachable, InvalidCertificate, Unknown,

    /** La page s'est arrêtée : son moteur de rendu a planté, ou Android l'a tué faute de RAM. */
    RendererGone,

    /** L'adresse mène à un fichier (PDF, archive…) et non à une page. */
    FileNotSupported,

    /** L'adresse mène à une autre application (`intent:`, `mailto:`…). */
    LinkNotSupported,

    /** La page demande un mot de passe HTTP que l'utilisateur n'a pas donné. */
    PasswordRequired,
}

/**
 * Ce que le moteur ne peut pas afficher et qui ne quitte donc pas la page : rien n'est téléchargé (hors MVP), aucune autre
 * application n'est lancée. [errorCause] : cause affichée quand il n'y a aucune page à laquelle revenir.
 */
enum class RefusedContent(val errorCause: LoadErrorCause) {
    File(LoadErrorCause.FileNotSupported),
    Link(LoadErrorCause.LinkNotSupported),
}

/** [warning] : avertissement de sécurité que l'utilisateur peut choisir de contourner (HTTP, certificat invalide). */
data class WebLoadError(val url: String?, val cause: LoadErrorCause, val warning: SecurityWarning? = null)

/** Traduit les codes `WebViewClient.ERROR_*` (valeurs constantes de l'API Android). */
internal fun loadErrorCauseOf(errorCode: Int): LoadErrorCause = when (errorCode) {
    ERROR_HOST_LOOKUP, ERROR_CONNECT, ERROR_IO, ERROR_TIMEOUT -> LoadErrorCause.Unreachable
    ERROR_FAILED_SSL_HANDSHAKE -> LoadErrorCause.InvalidCertificate
    else -> LoadErrorCause.Unknown
}

private const val ERROR_HOST_LOOKUP = -2
private const val ERROR_CONNECT = -6
private const val ERROR_IO = -7
private const val ERROR_TIMEOUT = -8
private const val ERROR_FAILED_SSL_HANDSHAKE = -11
