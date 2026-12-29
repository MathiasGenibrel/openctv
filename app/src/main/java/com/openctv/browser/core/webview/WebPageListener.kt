package com.openctv.browser.core.webview

/** Événements de chargement remontés par la WebView, tous sur le thread principal. */
interface WebPageListener {
    fun onPageStarted(url: String)
    fun onProgressChanged(progress: Int)
    fun onPageFinished(url: String)

    /**
     * La page principale [url] est déjà visible (premier rendu, avant la fin du chargement de ses
     * sous-ressources) : le voile de chargement peut disparaître, la barre de progression continue.
     */
    fun onPageCommitVisible(url: String)
    fun onLoadError(error: WebLoadError)

    /**
     * La page demandée est un fichier ou un lien vers une autre application : elle ne viendra pas, et aucun autre événement
     * ne le dira. [hasGesture] : l'utilisateur a cliqué, sur ce lien ou sur une adresse qui y redirige (une page tente
     * parfois d'ouvrir une application seule).
     */
    fun onContentRefused(content: RefusedContent, hasGesture: Boolean)

    /**
     * La page principale [url] s'affiche malgré un certificat invalide, parce que l'utilisateur a accordé une
     * exception pour cet hôte et ce certificat : la barre d'outils doit le dire.
     */
    fun onUnverifiedCertificateAccepted(url: String)

    /** Le titre de la page affichée est connu ou a changé (il peut arriver après la fin du chargement). */
    fun onTitleChanged(title: String)

    /**
     * L'adresse affichée a changé, y compris sans rechargement (navigation interne d'une application
     * monopage comme YouTube : `history.pushState`), avec l'état de l'historique de la WebView à cet instant.
     */
    fun onUrlChanged(url: String, canGoBack: Boolean, canGoForward: Boolean)

    /**
     * Le moteur de rendu de la page est mort (plantage, ou RAM reprise par Android) : sa WebView est inutilisable et
     * doit être remplacée. Dernier événement qu'elle envoie.
     */
    fun onRendererGone()
}
