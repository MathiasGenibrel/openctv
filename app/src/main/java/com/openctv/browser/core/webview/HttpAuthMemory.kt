package com.openctv.browser.core.webview

/**
 * Mots de passe HTTP confiés au moteur. OpenCTV n'en garde aucun, mais le moteur les retient en mémoire pour ne pas les
 * redemander à chaque page, et Android n'a pas d'API pour les lui faire oublier (`WebViewDatabase.clearHttpAuthUsernamePassword`
 * le dit). Seule la fin du processus les efface, alors qu'Android le garde bien après la fermeture de l'app : [endProcess]
 * l'arrête donc, seulement si un mot de passe a été donné. Thread principal.
 */
class HttpAuthMemory(private val endProcess: () -> Unit) {
    private var isUsed = false

    fun onPasswordGiven() {
        isUsed = true
    }

    /** L'utilisateur ferme l'app. À appeler en dernier : rien ne s'exécute après si le processus s'arrête. */
    fun forgetOnExit() {
        if (isUsed) endProcess()
    }
}
