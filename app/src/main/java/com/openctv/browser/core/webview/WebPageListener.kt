package com.openctv.browser.core.webview

/** Événements de chargement remontés par la WebView, tous sur le thread principal. */
interface WebPageListener {
    /**
     * Navigation de la page principale vers [url] acceptée (lien, redirection) : le moteur attend le serveur, la page
     * d'avant est toujours affichée. Ni `loadUrl`, ni l'historique, ni un rechargement, ni un formulaire n'y passent : seul
     * [onProgressChanged] les annonce, puis [onFormSent] pour un formulaire. [isRedirect] : suite de la navigation déjà en
     * attente, pas un nouveau lien. [hasGesture] : lien cliqué ; sinon la page navigue d'elle-même (`location.href`,
     * `<meta refresh>`). Une redirection garde l'origine de la navigation qu'elle poursuit.
     */
    fun onNavigationRequested(url: String, isRedirect: Boolean = false, hasGesture: Boolean = true)

    /** Page validée par le moteur : elle remplace la précédente. */
    fun onPageStarted(url: String)

    /** De 0 à 100, dès la demande au serveur. 100 sans page validée depuis cette demande : la navigation s'est arrêtée. */
    fun onProgressChanged(progress: Int)

    /** Fin de chargement de [url], qui n'est pas toujours la page affichée : Chromium « termine » aussi une adresse abandonnée. */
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
     * La page envoie un formulaire (POST), qui remplace la navigation en attente : le moteur ne le dit qu'à la requête, un instant
     * après l'avoir commencée.
     */
    fun onFormSent()

    /**
     * Le bloqueur a refusé [url], une publicité qui aurait remplacé la page. Une navigation déjà en attente
     * ([onNavigationRequested]) est perdue avec elle : le moteur n'en garde qu'une et l'a annulée pour le pop-up avant de
     * demander s'il pouvait le suivre.
     */
    fun onAdPopupRefused(url: String)

    /**
     * La page à actualiser vient d'un formulaire, qui serait envoyé une seconde fois (commande, message…) : rien n'est envoyé ni
     * rechargé, la page reste telle quelle.
     */
    fun onFormResubmissionRefused()

    /**
     * La page principale [url] s'affiche malgré un certificat invalide, parce que l'utilisateur a accordé une
     * exception pour cet hôte et ce certificat : la barre d'outils doit le dire.
     */
    fun onUnverifiedCertificateAccepted(url: String)

    /** Titre de la page affichée, connu ou changé : il peut arriver après la fin du chargement, et être répété. */
    fun onTitleChanged(title: String)

    /**
     * L'adresse affichée a changé, y compris sans rechargement (navigation interne d'une application
     * monopage comme YouTube : `history.pushState`), avec l'état de l'historique de la WebView à cet instant.
     */
    fun onUrlChanged(url: String, canGoBack: Boolean, canGoForward: Boolean)

    /** La page (ou un cadre) veut lire une vidéo protégée : [request] attend une réponse, tout de suite ou après une question. */
    fun onProtectedMediaRequested(request: ProtectedMediaRequest)

    /** Le moteur n'attend plus de réponse à [request] (page quittée, demande abandonnée) : la question disparaît. */
    fun onProtectedMediaWithdrawn(request: ProtectedMediaRequest)

    /** Le serveur demande un mot de passe pour la page ou une ressource de son hôte : [request] attend une réponse. */
    fun onHttpAuthRequested(request: HttpAuthRequest)

    /**
     * Le moteur de rendu de la page est mort (plantage, ou RAM reprise par Android) : sa WebView est inutilisable et
     * doit être remplacée. Dernier événement qu'elle envoie.
     */
    fun onRendererGone()
}
