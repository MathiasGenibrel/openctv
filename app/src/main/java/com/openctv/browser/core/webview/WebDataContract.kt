package com.openctv.browser.core.webview

import com.openctv.browser.core.common.Resource

/**
 * Données que le moteur WebView garde sur la TV pour les sites visités. Contrat du `core/webview` (seul endroit qui
 * touche à la WebView et à ses stockages) : les Réglages l'appellent sans connaître le moteur.
 *
 * Les deux effacements sont indépendants : l'échec de l'un n'empêche pas d'appeler l'autre.
 */
interface WebDataContract {
    /**
     * Cookies, stockage web (localStorage, IndexedDB, service workers et leur Cache Storage), cache HTTP et identifiants
     * d'authentification HTTP de tous les sites : l'utilisateur est déconnecté partout. Ces identifiants ne sont jamais écrits sur
     * la TV ; un moteur ancien ne les oublie qu'à la fermeture de l'app ([HttpAuthMemory]). Les exceptions de sécurité, les
     * zooms par site et les favoris ne sont pas ici et ne sont pas touchés. Le succès dit ce qui a pu rester.
     */
    suspend fun clearSiteData(): Resource<SiteDataErasure>

    /** Cache HTTP du moteur (images et fichiers temporaires). */
    suspend fun clearCache(): Resource<Unit>
}

/** Portée réelle d'un effacement réussi : elle dépend de l'âge du moteur de la TV. */
enum class SiteDataErasure {
    Complete,

    /** Moteur trop ancien : les service workers et leur Cache Storage, qu'aucune autre API n'efface, sont restés. */
    ServiceWorkersKept,
}

/** Sans moteur (tests, écrans sans WebView) : rien à effacer. */
object NoWebData : WebDataContract {
    override suspend fun clearSiteData(): Resource<SiteDataErasure> = Resource.Success(SiteDataErasure.Complete)
    override suspend fun clearCache(): Resource<Unit> = Resource.Success(Unit)
}
