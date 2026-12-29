package com.openctv.browser.features.browser.domain

import com.openctv.browser.features.bookmarks.domain.BookmarkUrl

/**
 * Navigation demandée que le moteur n'a pas encore validée (le serveur n'a pas répondu) : la WebView affiche toujours la
 * page d'avant, intacte. Elle se termine de l'une de ces façons :
 * - **validée** : `onPageStarted` (Chromium ne l'envoie qu'à ce moment), ou `onUrlChanged` pour une simple ancre ;
 * - **en erreur ou refusée** : `onLoadError` ;
 * - **arrêtée** par l'utilisateur : Arrêter ou Retour ;
 * - **remplacée** par une autre (second OK sur un lien, second Retour) : l'attente continue pour la nouvelle ;
 * - **abandonnée** par le moteur, sans page ni erreur (réponse 204, téléchargement, schéma refusé). Seul 100 % le dit : le
 *   moteur ne l'annonce jamais tant qu'une navigation attend. `onPageFinished` ne prouve rien : il vient aussi pour une
 *   navigation remplacée, après l'annonce de la nouvelle, et ne vient pas pour un téléchargement.
 *
 * Arrêtée ou abandonnée, la page d'avant redevient la page courante.
 */
data class PendingNavigation(
    /** Adresse demandée ; `null` quand le moteur ne la donne pas (Précédent, Suivant, Actualiser, formulaire). */
    val url: String? = null,
    /** La page encore affichée n'avait pas fini de charger : pas encore enregistrée, et sa propre fin peut arriver. */
    val isShownPageLoading: Boolean = false,
    /** Demandée par Retour ou Précédent : un nouvel appui recule encore, au lieu d'annuler le premier. */
    val isGoingBack: Boolean = false,
) {
    /** La fin de chargement de [finishedUrl] est celle de la page affichée ([shownUrl]), pas celle d'une adresse abandonnée. */
    fun isEndOfShownPage(finishedUrl: String, shownUrl: String?): Boolean =
        isShownPageLoading && isSameAddress(finishedUrl, shownUrl)
}

/** Même page demandée : `/` final, ancre et casse de l'hôte ignorés (`loadUrl("https://a.org")` charge `https://a.org/`). */
fun isSameAddress(first: String?, second: String?): Boolean =
    first != null && second != null && BookmarkUrl.normalize(first) == BookmarkUrl.normalize(second)
