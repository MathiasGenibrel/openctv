package com.openctv.browser.features.browser.domain

import com.openctv.browser.features.bookmarks.domain.BookmarkUrl

/** Ce que l'app sait du départ d'une navigation. */
enum class NavigationOrigin {
    /** Lien cliqué par l'utilisateur. */
    Click,

    /** La page, d'elle-même (`location.href`, `<meta refresh>`) : elle ne fait souvent que mener à une autre. */
    Page,

    /** Adresse ouverte par l'app, Précédent, Actualiser ou formulaire : jamais redemandée au moteur sans l'utilisateur. */
    Other,
}

/** Suite donnée à un lien que le moteur a abandonné pour un pop-up refusé ([PendingNavigation.urlToRelaunch]). */
enum class Relaunch {
    None,

    /** Prévue, pas encore remise au moteur : il finit peut-être encore l'ancienne demande, et un autre clic peut la rendre inutile. */
    Requested,

    /** Remise au moteur : c'est elle qu'il attend. */
    Sent,
}

/**
 * Navigation demandée que le moteur n'a pas encore validée (le serveur n'a pas répondu) : la WebView affiche toujours la
 * page d'avant, intacte. Elle se termine de l'une de ces façons :
 * - **validée** : `onPageStarted` (Chromium ne l'envoie qu'à ce moment), ou `onUrlChanged` pour une simple ancre ;
 * - **en erreur ou refusée** : `onLoadError` ;
 * - **arrêtée** par l'utilisateur : Arrêter ou Retour ;
 * - **remplacée** par une autre (second OK sur un lien, second Retour) : l'attente continue pour la nouvelle. Remplacée par un
 *   pop-up que le bloqueur refuse, il n'y a pas de nouvelle : le lien est relancé une fois ([urlToRelaunch]), sinon abandonné ;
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
    val origin: NavigationOrigin = NavigationOrigin.Other,
    val relaunch: Relaunch = Relaunch.None,
) {
    /**
     * Lien à redemander si le moteur l'a perdu ; `null` : adresse inconnue, déjà relancé (jamais de boucle), ou pas cliqué par
     * l'utilisateur. Une adresse ouverte par l'app n'a pas de site d'origine pour le moteur, qui lui joint alors tous les cookies
     * du site visé : une page ne doit pas pouvoir l'obtenir seule.
     */
    val urlToRelaunch: String? get() = url.takeIf { origin == NavigationOrigin.Click && relaunch == Relaunch.None }

    /** 100 % annoncé pour la demande perdue, alors que la relance n'est pas partie : ce n'est pas la fin de celle-ci. */
    fun isStaleEnd(progress: Int): Boolean = progress >= 100 && relaunch == Relaunch.Requested

    /**
     * La page mène à [url] : redirection de la navigation déjà en attente, ou nouveau lien qui la remplace. Le même lien demandé
     * de nouveau reste celui qui a déjà été relancé. Une relance pas encore partie est annulée : le moteur a mieux à suivre.
     */
    fun leadingTo(url: String, isRedirect: Boolean, hasGesture: Boolean): PendingNavigation {
        val pastRelaunch = if (relaunch == Relaunch.Sent) Relaunch.Sent else Relaunch.None
        if (isRedirect) return copy(url = url, relaunch = pastRelaunch)
        return copy(
            url = url,
            isGoingBack = false,
            origin = if (hasGesture) NavigationOrigin.Click else NavigationOrigin.Page,
            relaunch = if (isSameAddress(url, this.url)) pastRelaunch else Relaunch.None,
        )
    }

    /** Un formulaire a remplacé le lien attendu : son adresse n'est plus celle qui viendra, et il n'est jamais redemandé. */
    fun replacedByForm(): PendingNavigation =
        if (origin == NavigationOrigin.Other) this else PendingNavigation(isShownPageLoading = isShownPageLoading)

    /** La fin de chargement de [finishedUrl] est celle de la page affichée ([shownUrl]), pas celle d'une adresse abandonnée. */
    fun isEndOfShownPage(finishedUrl: String, shownUrl: String?): Boolean =
        isShownPageLoading && isSameAddress(finishedUrl, shownUrl)
}

/** Même page demandée : `/` final, ancre et casse de l'hôte ignorés (`loadUrl("https://a.org")` charge `https://a.org/`). */
fun isSameAddress(first: String?, second: String?): Boolean =
    first != null && second != null && BookmarkUrl.normalize(first) == BookmarkUrl.normalize(second)
