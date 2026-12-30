package com.openctv.browser.features.adblock.domain

import com.openctv.browser.core.common.Resource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * API du bloqueur de pubs pour l'UI (Réglages, menu du navigateur). Les sites sont désignés par leur
 * hôte ou une URL : `arte.tv`, `https://www.arte.tv/fr/` (un site désactivé couvre ses sous-domaines).
 */
interface AdBlockContract {

    /** État des listes de filtres : dernière mise à jour, mise à jour en cours, dernière erreur. */
    val filterLists: StateFlow<FilterListsState>

    /**
     * Charge les listes en cache, sans bloquer la navigation ni toucher au réseau ([refreshIfStale]).
     * Appelée une fois au démarrage de l'application ; les appels suivants sont sans effet.
     */
    fun start()

    /** `true` une fois le cache lu, même absent ou illisible : [awaitCachedLists] n'a alors plus rien à attendre. */
    val areCachedListsLoaded: Boolean

    /**
     * Attend que les listes en cache soient actives, au plus 300 ms : une page ouverte dès le démarrage (page de démarrage,
     * ou page restaurée après la mort du processus) serait sinon affichée avec ses publicités.
     */
    suspend fun awaitCachedLists()

    /**
     * Télécharge les listes périmées, absentes ou illisibles, et elles seules. À appeler à chaque passage au premier plan
     * et à annuler ensuite : après un échec, quelques nouveaux essais de plus en plus espacés, puis plus rien ; aucun
     * essai une fois l'application quittée (un téléchargement commencé se termine).
     */
    suspend fun refreshIfStale()

    /**
     * Télécharge toutes les listes maintenant (geste de l'utilisateur). `Resource.Error` si le téléchargement échoue
     * (l'ancienne liste reste active), `Resource.Loading` si une mise à jour est déjà en cours.
     */
    suspend fun refreshNow(): Resource<Unit>

    /** `true` tant que le blocage n'est pas désactivé pour [site] (l'interrupteur global est dans les Réglages). */
    fun isEnabledForSite(site: String): Flow<Boolean>

    /**
     * Persiste le choix et attend que le moteur l'applique (2 s au plus) : la page peut être rechargée au retour.
     * `Resource.Error` si le stockage échoue.
     */
    suspend fun setEnabledForSite(site: String, isEnabled: Boolean): Resource<Unit>

    /** Requêtes bloquées pour [site] depuis le lancement de l'application (en mémoire). */
    fun blockedCount(site: String): Flow<Int>
}
