package com.openctv.browser.features.browser.domain

import com.openctv.browser.features.search.domain.SearchRequest

/**
 * Ce qui recouvre la page, de la couche la plus haute à la plus basse : plein écran vidéo > historique > saisie d'adresse > menu >
 * question de la page > mode interface > page. La couche la plus haute capte Retour ([backAction]) et le D-pad avant les autres.
 *
 * Une seule valeur pour toutes les couches : chaque transition est atomique, l'écran ne voit jamais
 * d'état intermédiaire (ex. saisie fermée mais mode interface pas encore quitté).
 */
data class BrowserLayers(
    /** Saisie d'adresse ouverte en surcouche (`null` = fermée). */
    val addressInput: SearchRequest? = null,
    /** Menu ouvert en surcouche (contenu : #10). */
    val isMenuOpen: Boolean = false,
    /** Où va le D-pad quand aucune surcouche n'est ouverte. */
    val mode: BrowserMode = BrowserMode.Page,
    /** Vidéo en plein écran : couche la plus haute, elle reçoit toutes les touches (hors Retour). */
    val isFullscreen: Boolean = false,
    /** Panneau « Options avancées » déplié sur un avertissement de sécurité : Retour le replie d'abord. */
    val isWarningOptionsOpen: Boolean = false,
    /** Historique ouvert en surcouche plein écran (depuis le menu, qui s'est fermé) : il traite Retour lui-même. */
    val isHistoryOpen: Boolean = false,
    /**
     * Question de la page (vidéo protégée, mot de passe) en attente de réponse. Posée pendant que l'utilisateur est dans le menu,
     * la saisie ou l'historique, elle attend qu'il en sorte ([isPageQuestionShown]) ; le plein écran, lui, se ferme pour elle.
     */
    val pageQuestion: PageQuestion? = null,
) {
    val isAddressInputOpen: Boolean get() = addressInput != null

    /** Une surcouche modale a le focus : les touches de bascule page ↔ interface lui sont laissées. */
    val isOverlayOpen: Boolean get() = isAboveQuestionOpen || pageQuestion != null

    private val isAboveQuestionOpen: Boolean get() = isAddressInputOpen || isMenuOpen || isFullscreen || isHistoryOpen

    /** La question est la couche la plus haute : affichée et focalisée. Composée sous une autre, elle lui prendrait le focus. */
    val isPageQuestionShown: Boolean get() = pageQuestion != null && !isAboveQuestionOpen

    /** Une surcouche opaque recouvre toute la page : elle reste vivante dessous, mais la dessiner ne montrerait rien. */
    val isPageCovered: Boolean get() = isAddressInputOpen || isHistoryOpen

    val isInterfaceMode: Boolean get() = mode == BrowserMode.Interface

    /**
     * Le navigateur traite Retour lui-même ([backAction]). Saisie et Historique s'en chargent quand ils sont affichés, donc
     * pas sous une vidéo plein écran, qui les retire de l'écran : sans personne pour le traiter, Retour fermerait l'app.
     */
    val isBackHandledByBrowser: Boolean get() = isFullscreen || (!isAddressInputOpen && !isHistoryOpen)
}

/** Effet de la touche Retour, décidé par [backAction]. */
enum class BackAction {
    ExitFullscreen, CloseHistory, CloseAddressInput, CloseMenu,

    /** Question de la page : Retour répond non. */
    RefusePageQuestion,
    ExitInterface,

    /** Avertissement de sécurité aux options avancées dépliées : on les replie, sans quitter l'avertissement. */
    CollapseWarningOptions,

    /** Écran d'erreur dont la page n'est pas dans l'historique : on retrouve la page affichée avant, sans reculer. */
    DismissError,

    /** Navigation qui attend encore le serveur : on l'arrête, la page d'avant n'a pas bougé. */
    CancelLoading,
    GoBackInHistory, LeaveBrowser,
}

/**
 * Page que la WebView affiche encore sous un écran d'erreur, parce que la page en échec n'est pas entrée dans son
 * historique : Retour la ré-affiche ([BackAction.DismissError]) au lieu de reculer d'un cran, qui la sauterait.
 */
enum class PageUnderError {
    /**
     * Aucun écran d'erreur, page en échec entrée dans l'historique, ou page d'avant qui n'a rien à montrer : Retour recule
     * normalement.
     */
    None,

    /**
     * Avertissement de sécurité (HTTP, certificat refusé) : la navigation a été refusée avant d'aboutir, la page
     * d'avant est intacte, même quand elle est la première de l'historique.
     */
    BehindSecurityWarning,

    /** Erreur de chargement ordinaire : la page d'avant n'est ré-affichée que si l'historique remonte au-delà. */
    BehindLoadError,
}

/**
 * Retour retire la couche la plus haute ; sur la page seule, il ré-affiche la page restée sous un écran d'erreur
 * ([pageUnderError]), annule la navigation en attente au-dessus d'une page ([isLoadingCancelable]), recule dans
 * l'historique, puis revient à l'accueil. Jamais de sortie de l'application depuis le navigateur.
 */
fun BrowserLayers.backAction(
    canGoBack: Boolean,
    pageUnderError: PageUnderError = PageUnderError.None,
    isLoadingCancelable: Boolean = false,
): BackAction {
    val isPreviousPageShownAgain = when (pageUnderError) {
        PageUnderError.None -> false
        PageUnderError.BehindSecurityWarning -> true
        PageUnderError.BehindLoadError -> canGoBack
    }
    return when {
        isFullscreen -> BackAction.ExitFullscreen
        isHistoryOpen -> BackAction.CloseHistory
        isAddressInputOpen -> BackAction.CloseAddressInput
        isMenuOpen -> BackAction.CloseMenu
        pageQuestion != null -> BackAction.RefusePageQuestion
        isInterfaceMode -> BackAction.ExitInterface
        isWarningOptionsOpen -> BackAction.CollapseWarningOptions
        isPreviousPageShownAgain -> BackAction.DismissError
        isLoadingCancelable -> BackAction.CancelLoading
        canGoBack -> BackAction.GoBackInHistory
        else -> BackAction.LeaveBrowser
    }
}
