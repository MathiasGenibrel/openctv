package com.openctv.browser.core.webview

/**
 * Demande du moteur qui attend une réponse de l'app. Android en veut une et une seule (une seconde lève une exception) :
 * la première l'emporte, et plus aucune ne part après [withdraw]. Thread principal.
 */
abstract class EngineRequest {
    private var isSettled = false

    /** Refus venu de l'app (page quittée, moteur mort…) : l'utilisateur n'a rien choisi. */
    abstract fun dismiss()

    /** Le moteur a retiré sa demande : il n'attend plus rien. */
    fun withdraw() {
        isSettled = true
    }

    protected fun answerOnce(answer: () -> Unit) {
        if (isSettled) return
        isSettled = true
        answer()
    }
}

/** Le cadre d'origine [origin] (`https://hôte[:port]`, pas forcément celle de la page) veut lire une vidéo protégée (DRM). */
class ProtectedMediaRequest(
    val origin: String,
    private val onAnswer: (isGranted: Boolean) -> Unit,
) : EngineRequest() {
    fun grant() = answerOnce { onAnswer(true) }

    override fun dismiss() = answerOnce { onAnswer(false) }
}

/**
 * [host] demande un nom d'utilisateur et un mot de passe (authentification HTTP). Ils ne font que passer par [proceed] : ni
 * cette demande ni l'app ne les gardent ([HttpAuthMemory] pour ce qu'en fait le moteur).
 */
class HttpAuthRequest(
    val host: String,
    /** Espace protégé annoncé par le serveur : distingue deux mots de passe d'un même hôte. Texte du site, jamais affiché. */
    val realm: String,
    /** La page elle-même attend ce mot de passe ; sinon c'est une ressource de la page affichée. */
    val isForPage: Boolean,
    /** Page en HTTP : le mot de passe part en clair. */
    val isInClear: Boolean,
    /** Le serveur vient de refuser le mot de passe donné. */
    val isRetry: Boolean,
    private val onProceed: (user: String, password: String) -> Unit,
    private val onCancel: (stopsPage: Boolean) -> Unit,
) : EngineRequest() {
    fun proceed(user: String, password: String) = answerOnce { onProceed(user, password) }

    /** L'utilisateur renonce : la page qui attendait est arrêtée, sinon le moteur afficherait la réponse 401, souvent vide. */
    fun cancel() = answerOnce { onCancel(isForPage) }

    /** N'arrête rien : une autre page est peut-être déjà en route. */
    override fun dismiss() = answerOnce { onCancel(false) }
}
