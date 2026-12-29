package com.openctv.browser.features.browser.domain

import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.security.SiteHost
import com.openctv.browser.core.webview.EngineRequest
import com.openctv.browser.core.webview.HttpAuthRequest
import com.openctv.browser.core.webview.ProtectedMediaRequest

/** Question posée à l'utilisateur au nom de la page, dans un panneau modal ([BrowserLayers.pageQuestion]). */
sealed interface PageQuestion {
    /**
     * [site] veut lire une vidéo protégée (DRM). [pageHost] : hôte de la page qui l'affiche, quand ce n'est pas lui (lecteur
     * intégré).
     */
    data class ProtectedMedia(val site: SiteException.ProtectedMedia, val pageHost: String?) : PageQuestion

    /** [host] demande un nom d'utilisateur et un mot de passe. */
    data class SignIn(
        val host: String,
        /** Cf. [HttpAuthRequest.realm] : jamais affiché. */
        val realm: String,
        val isForPage: Boolean,
        val isInClear: Boolean,
        /** Mots de passe déjà refusés par le serveur : chaque refus est une nouvelle question, aux champs vides. */
        val rejectedCount: Int = 0,
        /** Nom d'utilisateur du dernier essai refusé, pour ne pas le ressaisir ; en mémoire seulement. */
        val user: String = "",
    ) : PageQuestion {
        internal fun isSameSpace(other: SignIn) = host == other.host && realm == other.realm
    }
}

/**
 * Demandes de la page qui attendent l'utilisateur : une question à la fois, dans l'ordre d'arrivée, et la même réponse pour
 * toutes les demandes identiques. Aucune ne reste sans réponse ([closeAll]), et un refus vaut pour la suite : une page qui
 * insiste n'obtient pas une nouvelle question. Thread principal.
 *
 * [onCurrentChanged] reçoit la question à afficher, `null` quand il n'y en a plus.
 */
class PageQuestions(
    private val exceptions: SecurityExceptionsContract,
    private val onCurrentChanged: (PageQuestion?) -> Unit,
) {
    private class Waiting(val question: PageQuestion, val request: EngineRequest)

    private var waiting = emptyList<Waiting>()
    private val current: PageQuestion? get() = waiting.firstOrNull()?.question

    /** Refus de l'utilisateur, valables jusqu'à ce qu'il rouvre ou actualise lui-même une page ([forgetRefusals]). */
    private val refusedMedia = mutableSetOf<SiteException.ProtectedMedia>()

    /** Hôtes dont une ressource s'est vu refuser un mot de passe, pour la même durée. Une page protégée, elle, demande toujours. */
    private val refusedSignIns = mutableSetOf<String>()

    /** Dernière question à laquelle un mot de passe a été donné : le serveur le refuse peut-être ([HttpAuthRequest.isRetry]). */
    private var lastSignIn: PageQuestion.SignIn? = null

    /** [pageUrl] : page affichée ; [isPageVisible] faux : un autre écran la recouvre, la question n'aurait pas de sens. */
    fun askProtectedMedia(request: ProtectedMediaRequest, pageUrl: String, isPageVisible: Boolean) {
        val site = SiteException.ProtectedMedia.of(request.origin)
        val isHttpsPage = pageUrl.trim().startsWith("https://", ignoreCase = true)
        val pageHost = SiteHost.of(pageUrl).takeIf { it != SiteHost.of(request.origin) }
        when {
            site == null || !isHttpsPage -> request.dismiss()
            exceptions.isAllowed(site) -> request.grant()
            !isPageVisible || site in refusedMedia -> request.dismiss()
            else -> ask(PageQuestion.ProtectedMedia(site, pageHost), request)
        }
    }

    fun askSignIn(request: HttpAuthRequest, isPageVisible: Boolean) {
        val isAlreadyRefused = !request.isForPage && request.host in refusedSignIns
        if (!isPageVisible || isAlreadyRefused) return request.cancel()
        val question = PageQuestion.SignIn(request.host, request.realm, request.isForPage, request.isInClear)
        val rejected = lastSignIn?.takeIf { request.isRetry && it.isSameSpace(question) }
        val rejectedCount = if (request.isRetry) (rejected?.rejectedCount ?: 0) + 1 else 0
        ask(question.copy(rejectedCount = rejectedCount, user = rejected?.user.orEmpty()), request)
    }

    private fun ask(question: PageQuestion, request: EngineRequest) {
        waiting = waiting + Waiting(question, request)
        publish()
    }

    /** L'utilisateur autorise [asked]. Sans effet si l'écran montre déjà une autre question : jamais un site pour un autre. */
    fun grant(asked: PageQuestion.ProtectedMedia) {
        if (asked != current) return
        settle({ it.question == asked }) { (it as ProtectedMediaRequest).grant() }
    }

    /** Nom d'utilisateur et mot de passe pour [asked], donnés aussi aux autres demandes du même espace protégé. */
    fun signIn(asked: PageQuestion.SignIn, user: String, password: String) {
        if (asked != current) return
        lastSignIn = asked.copy(user = user)
        settle({ asked.isSameSpaceAs(it) }) { (it as HttpAuthRequest).proceed(user, password) }
    }

    /** L'utilisateur refuse la question affichée, renvoyée ; `null` s'il n'y en a aucune. */
    fun refuse(): PageQuestion? {
        val refused = current ?: return null
        when (refused) {
            is PageQuestion.ProtectedMedia -> {
                refusedMedia += refused.site
                settle({ (it.question as? PageQuestion.ProtectedMedia)?.site == refused.site }, EngineRequest::dismiss)
            }
            is PageQuestion.SignIn -> {
                if (!refused.isForPage) refusedSignIns += refused.host
                settle({ refused.isSameSpaceAs(it) && it.isForPage == refused.isForPage }) { (it as HttpAuthRequest).cancel() }
            }
        }
        return refused
    }

    /** Le moteur n'attend plus de réponse à [request] : la question disparaît, sans valoir un refus. */
    fun onWithdrawn(request: EngineRequest) {
        waiting = waiting.filterNot { it.request === request }
        publish()
    }

    /** La page qui attendait son mot de passe ne viendra pas. */
    fun onNavigationAbandoned() = settle({ it.isForPage }, EngineRequest::dismiss)

    /**
     * Page remplacée : ses demandes n'intéressent plus personne. Les refus restent : une page qui se recharge toutes les minutes
     * poserait sinon la même question à chaque fois.
     */
    fun onNewPage() {
        closeAll()
        lastSignIn = null
    }

    /** L'utilisateur ouvre ou actualise lui-même une page : il est de nouveau d'accord pour qu'on lui demande. */
    fun forgetRefusals() {
        refusedMedia.clear()
        refusedSignIns.clear()
    }

    /** Page quittée, en échec, ou moteur mort : chaque demande encore ouverte reçoit un refus que l'utilisateur n'a pas choisi. */
    fun closeAll() = settle({ true }, EngineRequest::dismiss)

    /** Les demandes quittent la file avant d'être servies : ce que déclenche la réponse trouve une file à jour. */
    private fun settle(isConcerned: (Waiting) -> Boolean, answer: (EngineRequest) -> Unit) {
        val (concerned, others) = waiting.partition(isConcerned)
        waiting = others
        publish()
        concerned.forEach { answer(it.request) }
    }

    private fun publish() = onCurrentChanged(current)

    private fun PageQuestion.SignIn.isSameSpaceAs(other: Waiting): Boolean =
        (other.question as? PageQuestion.SignIn)?.let(::isSameSpace) == true

    private val Waiting.isForPage: Boolean get() = (question as? PageQuestion.SignIn)?.isForPage == true
}
