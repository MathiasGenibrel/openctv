package com.openctv.browser.core.navigation

import androidx.compose.runtime.saveable.Saver
import com.openctv.browser.core.security.WebAddress
import com.openctv.browser.core.webview.WebNavigationPolicy

/**
 * Destinations de plus haut niveau, hissées dans l'activité. Volontairement minimal : l'accueil et la
 * barre d'outils s'appuient dessus sans dépendance de navigation supplémentaire.
 *
 * La saisie d'adresse / recherche n'est pas une destination : c'est une surcouche de l'écran qui l'ouvre
 * (accueil ou navigateur), qui reste ainsi vivant dessous (page, historique et focus conservés).
 */
sealed interface Destination {
    /**
     * Peut-elle s'afficher ? Une page (de démarrage, restaurée, ouverte dès l'accueil affiché) attend la lecture de ses
     * stockages ([PageStores]) et les filtres en cache, l'écran de démarrage restant à sa place. Les autres écrans n'en
     * dépendent pas.
     */
    fun isReady(isPageReady: Boolean): Boolean = this !is Browser || isPageReady

    data object Home : Destination
    data object Settings : Destination

    /** Historique ; [focusedEntryId] = entrée à refocaliser en y revenant (celle qui a ouvert la page quittée). */
    data class History(val focusedEntryId: Long? = null) : Destination

    /**
     * Navigateur sur [url]. [openedFromHistoryEntry] : page rouverte depuis l'écran Historique (cette entrée) ; Retour
     * depuis la première page y revient alors, sur cette entrée, au lieu de l'accueil (cf. [returnTo]).
     */
    data class Browser(val url: String, val openedFromHistoryEntry: Long? = null) : Destination {
        /** Écran où ramène Retour quand la page n'a plus d'historique. « Accueil » mène toujours à l'accueil. */
        val returnTo: Destination get() = openedFromHistoryEntry?.let(::History) ?: Home
    }

    companion object {
        /**
         * Limite d'une adresse sauvegardée : tout l'état de l'app doit tenir dans 1 Mo (Binder), sinon Android la ferme, et
         * une page choisit librement la longueur de la sienne (`pushState`).
         */
        internal const val MaxSavedUrlLength = 32_768

        /**
         * Adresse à rouvrir si Android tue l'app en arrière-plan : la page affichée [shownUrl], même sous un avertissement
         * (il se représentera). [savedUrl] est gardée quand [shownUrl] ne pourrait pas être rouverte (`about:blank`,
         * `blob:`…) ou dépasse [MaxSavedUrlLength].
         */
        fun urlToReopen(savedUrl: String, shownUrl: String): String {
            val canBeReopened = WebNavigationPolicy.isUrlAllowed(shownUrl) && shownUrl.length <= MaxSavedUrlLength
            return if (canBeReopened) shownUrl else savedUrl
        }

        private const val HomeToken = "home"
        private const val SettingsToken = "settings"
        private const val HistoryToken = "history"
        private const val HistoryEntryPrefix = "history:"
        private const val BrowserPrefix = "browser:"

        /** `browser-from-history:<id>:<url>` : l'identifiant (chiffres) précède l'adresse, qui peut contenir des `:`. */
        private const val BrowserFromHistoryPrefix = "browser-from-history:"

        internal fun encode(destination: Destination): String = when (destination) {
            Home -> HomeToken
            Settings -> SettingsToken
            is History -> destination.focusedEntryId?.let { HistoryEntryPrefix + it } ?: HistoryToken
            is Browser -> {
                // Une ancienne entrée de l'historique peut porter un mot de passe : jamais dans l'état sauvegardé.
                val url = WebAddress.withoutCredentials(destination.url)
                destination.openedFromHistoryEntry?.let { "$BrowserFromHistoryPrefix$it:$url" } ?: (BrowserPrefix + url)
            }
        }

        /** Jeton inconnu (ancienne sauvegarde, dont l'ex-destination « search: ») : accueil. */
        internal fun decode(token: String): Destination = when {
            token == SettingsToken -> Settings
            token == HistoryToken -> History()
            token.startsWith(HistoryEntryPrefix) -> History(token.removePrefix(HistoryEntryPrefix).toLongOrNull())
            token.startsWith(BrowserPrefix) -> Browser(token.removePrefix(BrowserPrefix))
            token.startsWith(BrowserFromHistoryPrefix) -> browserFromHistory(token.removePrefix(BrowserFromHistoryPrefix))
            else -> Home
        }

        private fun browserFromHistory(rest: String): Destination {
            val entryId = rest.substringBefore(':').toLongOrNull()
            val url = rest.substringAfter(':')
            return Browser(url, openedFromHistoryEntry = entryId)
        }

        val Saver: Saver<Destination, String> = Saver(save = { encode(it) }, restore = { decode(it) })

        /**
         * Pour une destination encore inconnue (`null` = lancement en cours de résolution) : rien n'est
         * sauvegardé, la résolution reprend donc au lancement. Une fois la destination connue, elle est
         * restaurée telle quelle après une recréation de l'activité.
         */
        val NullableSaver: Saver<Destination?, String> = Saver(
            save = { destination -> destination?.let { encode(it) } },
            restore = { decode(it) },
        )
    }
}
