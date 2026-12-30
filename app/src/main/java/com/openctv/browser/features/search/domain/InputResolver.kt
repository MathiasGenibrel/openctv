package com.openctv.browser.features.search.domain

import com.openctv.browser.core.security.WebAddress
import com.openctv.browser.features.settings.domain.SearchEngine

/**
 * Décide si la saisie est une adresse ([WebAddress]) ou une recherche. Pur et local : rien n'est envoyé au réseau.
 *
 * - une adresse web (`https://…`, `arte.tv`, `192.168.1.10:3000`, `[fd00::1]`) : ouverte sans ses identifiants éventuels ;
 * - saisie illisible qui peut contenir un mot de passe (`http://admin:a/b@nas/`) : [ResolvedInput.Invalid] ;
 * - tout le reste (mots, espaces, `nom@exemple.com`, autres schémas comme `javascript:` ou `file://`) : recherche.
 *
 * Des identifiants tapés ne quittent donc jamais la saisie : ni ouverts, ni affichés, ni cherchés, ni mémorisés. Seule
 * exception, indiscernable d'une phrase : un mot de passe avec des espaces, tapé sans schéma ([WebAddress.mayHoldCredentials]).
 */
object InputResolver {
    private val Whitespace = Regex("\\s+")

    /** `null` si la saisie est vide. */
    fun resolve(raw: String, engine: SearchEngine): ResolvedInput? {
        val input = raw.trim()
        if (input.isEmpty()) return null
        val address = WebAddress.fromInput(input)
        if (address != null) return ResolvedInput.Url(address)
        if (WebAddress.mayHoldCredentials(input)) return ResolvedInput.Invalid
        val query = input.replace(Whitespace, " ")
        return ResolvedInput.Search(query, engine.searchUrl(query))
    }
}
