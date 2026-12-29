package com.openctv.browser.core.webview

import com.openctv.browser.core.security.SiteHost

/**
 * Page à laquelle appartient une requête, vue du thread de `shouldInterceptRequest` : c'est elle qui décide de l'exception
 * « bloqueur coupé sur ce site », des règles par domaine et du compteur. Kotlin pur, une instance par WebView.
 *
 * Le moteur annonce une page (`onPageStarted`) par la file du thread principal, alors que ses premières ressources sont déjà
 * demandées sur un thread de fond : à cet instant, la page affichée est encore la précédente. La page demandée fait donc foi
 * pour les requêtes qu'elle a émises, reconnues à leur `Referer`. Le `Referer` ne désigne jamais la page à lui seul : pour une
 * ressource demandée par un cadre ou une feuille de style tiers, c'est l'adresse du tiers.
 *
 * Champs `@Volatile` écrits rarement ; [pageOf] est appelé pour chaque requête : ni verrou ni allocation.
 */
class RequestPage {
    private class Requested(val url: String, val authority: String?)

    /** Page principale demandée et pas encore commencée. */
    @Volatile
    private var requested: Requested? = null

    /** Dernière page principale commencée. */
    @Volatile
    var shownUrl: String? = null
        private set

    /** La page principale [url] est demandée (`loadUrl`, lien suivi, redirection). */
    fun onMainFrameRequest(url: String) {
        requested = Requested(url, SiteHost.of(url)?.let { "$SchemeSeparator$it" })
    }

    /** La page principale [url] commence : toutes les requêtes suivantes sont les siennes. */
    fun onPageStarted(url: String) {
        shownUrl = url
        requested = null
    }

    /** La page demandée n'arrivera pas (fichier, lien refusé) : la page affichée reste la bonne. */
    fun onNavigationAbandoned() {
        requested = null
    }

    /** Page de la requête dont l'en-tête `Referer` est [referer] ; `null` si aucune page n'est connue. */
    fun pageOf(referer: String?): String? {
        // Lue avant la page affichée, dans l'ordre inverse d'onPageStarted : jamais de retour à la page précédente.
        val next = requested ?: return shownUrl
        val shown = shownUrl
        val isFirstPage = shown == null
        return if (isFirstPage || isFrom(referer, next)) next.url else shown
    }

    /** [referer] a-t-il le même hôte que la page demandée ? Schéma et port ignorés (redirection HTTPS du moteur). */
    private fun isFrom(referer: String?, page: Requested): Boolean {
        val authority = page.authority ?: return false
        val start = referer?.indexOf(SchemeSeparator) ?: return false
        val isSameStart = start >= 0 && referer.regionMatches(start, authority, 0, authority.length, ignoreCase = true)
        if (!isSameStart) return false
        val next = referer.getOrNull(start + authority.length)
        return next == null || next in AfterHost
    }

    private companion object {
        const val SchemeSeparator = "://"
        const val AfterHost = "/:?#"
    }
}
