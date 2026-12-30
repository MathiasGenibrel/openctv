package com.openctv.browser.features.settings.domain

import com.openctv.browser.core.security.WebAddress

/** Page affichée au lancement d'OpenCTV. */
sealed interface StartPage {
    /** Écran d'accueil OpenCTV (par défaut). */
    data object Home : StartPage

    /** Dernière page visitée ; l'accueil tant qu'aucune page n'a été visitée. */
    data object LastPage : StartPage

    /** Un site précis, toujours une URL `http`/`https` (voir [fromInput]). */
    data class Site(val url: String) : StartPage

    companion object {
        val Default: StartPage = Home

        /**
         * Construit un [Site] depuis une saisie libre, lue comme dans la barre d'adresse ([WebAddress]) : schéma ajouté
         * au besoin, identifiants retirés. `null` si la barre n'en ferait pas une adresse (« arte » y est une recherche).
         */
        fun fromInput(raw: String): Site? = WebAddress.fromInput(raw)?.let(::Site)
    }
}
