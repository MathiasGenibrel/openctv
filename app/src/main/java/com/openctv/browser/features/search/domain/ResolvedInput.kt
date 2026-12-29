package com.openctv.browser.features.search.domain

/** Ce que la saisie de l'utilisateur désigne. Une `url` est toujours une URL `http`/`https` à ouvrir, sans identifiants. */
sealed interface ResolvedInput {
    /** Une adresse de site (`arte.tv`, `https://example.org`, `localhost:8080`, `192.168.1.10`, `[fd00::1]`). */
    data class Url(val url: String) : ResolvedInput

    /** Une recherche : [url] est la page de résultats du moteur courant. */
    data class Search(val query: String, val url: String) : ResolvedInput

    /** Adresse illisible qui peut contenir un mot de passe : ni ouverte, ni envoyée au moteur, ni mémorisée. */
    data object Invalid : ResolvedInput
}
