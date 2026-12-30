package com.openctv.browser.features.browser.domain

import com.openctv.browser.core.webview.MediaCommand
import com.openctv.browser.core.webview.ScrollDirection

/** Ordre adressé à la vue, qui l'exécute sur sa WebView (la vue exécute, le ViewModel décide). */
sealed interface BrowserCommand {
    /** L'ordre vise la page dans sa WebView : il est abandonné si elle meurt. Sinon il concerne l'écran et reste valable. */
    val targetsPage: Boolean get() = true

    /** [isRelaunch] : lien perdu à cause d'un pop-up refusé, redemandé par l'app ; un autre clic le périme ([PageSession.onCommandDue]). */
    data class Load(val url: String, val isRelaunch: Boolean = false) : BrowserCommand
    data object GoBack : BrowserCommand
    data object GoForward : BrowserCommand
    data object Reload : BrowserCommand
    data object Stop : BrowserCommand

    /** Demander au lecteur de quitter le plein écran (la vue appelle `onCustomViewHidden`). */
    data object ExitFullscreen : BrowserCommand

    /** Retour depuis la première page : quitter le navigateur vers l'écran d'où l'on vient (accueil, Historique). */
    data object Close : BrowserCommand {
        override val targetsPage get() = false
    }

    /** « Accueil » (menu, écran d'erreur) : quitter le navigateur vers l'accueil, quel que soit l'écran d'origine. */
    data object GoHome : BrowserCommand {
        override val targetsPage get() = false
    }

    /** Chaîne + / − : défile la WebView d'un écran. */
    data class ScrollPage(val direction: ScrollDirection) : BrowserCommand

    /** Touche média : commande sur la vidéo de la page. */
    data class Media(val command: MediaCommand) : BrowserCommand
}
