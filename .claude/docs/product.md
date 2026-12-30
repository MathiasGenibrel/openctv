# Brief produit — OpenCTV

> À lire **avant toute tâche**. Ce document explique ce qu'on construit, pour qui, et ce qui fera
> réussir ou échouer le projet. Les docs `architecture.md` et `conventions.md` disent *comment* coder ;
> celui-ci dit *quoi* et *pourquoi*.

## Pourquoi ce projet existe

Les téléviseurs Android TV / Google TV (ici une TCL) n'ont pas de navigateur digne de ce nom :
Chrome n'existe pas en version TV, et les navigateurs du Play Store sont soit laids, soit truffés de
publicités, soit inutilisables à la télécommande. Le propriétaire de la TV a déjà dû désactiver les
applications publicitaires et de télémétrie du constructeur : **OpenCTV ne doit pas réintroduire ce
qu'on vient de retirer.**

OpenCTV est un **navigateur web pour Android TV**, au design soigné, pilotable entièrement à la
télécommande, **sans publicité, sans télémétrie, sans compte**.

## Pour qui

Une personne assise dans son canapé, à 3 mètres de l'écran, avec une télécommande à **croix
directionnelle (D-pad) + OK + Retour**. Pas de souris, pas de clavier physique, pas d'écran tactile.
Chaque interaction est évaluée à cette aune : *est-ce faisable en quelques appuis, sans se perdre ?*

## Moteur

On **n'embarque pas** Chromium et on ne le forke pas. On utilise **Android System WebView**
(`android.webkit.WebView`), le moteur Chromium déjà installé et mis à jour par Google sur la TV
(`com.google.android.webview`). Toute la valeur d'OpenCTV est dans l'UX autour du moteur.

Conséquences à garder en tête :
- La version du moteur dépend de la TV, pas de nous : ne pas supposer une API WebView récente sans
  vérifier `WebViewCompat` / `WebViewFeature.isFeatureSupported(...)`.
- Pas d'extensions (pas d'uBlock Origin) : le blocage de pubs est **notre** code.
- Certains sites refusent les WebViews ou leur niveau de DRM : c'est une limite connue, pas un bug à corriger
  à tout prix. OpenCTV, lui, n'interdit pas les vidéos protégées : il demande, site par site (enjeu 4).

## Périmètre de la version minimale (MVP)

| Fonctionnalité | Ce qui est attendu |
|---|---|
| **Accueil** | Écran soigné, lisible à 3 m : favoris en grille, champ de recherche, accès rapide. C'est la vitrine du projet. |
| **Barre d'adresse / recherche** | Saisie au clavier TV (IME système), détection URL vs recherche, moteur de recherche configurable parmi : **DuckDuckGo (défaut)**, Google, Bing, Qwant, Ecosia, Brave Search. **Suggestions locales uniquement** : favoris + recherches récentes stockées sur la TV ; aucune frappe n'est envoyée au réseau. |
| **Page de démarrage** | Configurable : **Écran d'accueil OpenCTV** (défaut) / Reprendre la dernière page / Un site précis. |
| **Écran Réglages** | Ouvert depuis l'engrenage de l'accueil : page de démarrage, moteur de recherche, masquage automatique de l'interface. Entièrement utilisable au D-pad. |
| **Masquage auto du HUD** | L'interface (barre d'adresse, menus) se masque après 3 / 5 / 10 s ou Jamais (**5 s par défaut**). Le premier appui sur la télécommande ne fait que réafficher le HUD, sans déclencher d'action. |
| **Favoris** | Ajouter / retirer / ouvrir, persistés localement. Nommés d'après le titre de la page ; ouvrent exactement l'adresse enregistrée. |
| **Curseur virtuel** | Pointeur à l'écran déplacé par le D-pad, OK = clic, défilement quand le pointeur touche un bord. **C'est le cœur du produit** (voir enjeux). |
| **Bloqueur de pubs** | Filtrage des requêtes à partir de listes type EasyList, via `WebViewClient.shouldInterceptRequest`. Activable/désactivable par site : la page ouverte est rechargée. **Pop-ups publicitaires** refusés, ils remplaceraient la page (ce qui passe encore : `conventions.md`). **Bandeaux de cookies** (réglage, activé par défaut) : liste « EasyList Cookie » (scripts des plateformes de consentement bloqués, donc « refus par défaut », + bandeaux restants masqués par une feuille de style). |

**Hors MVP** (ne pas implémenter sans tâche dédiée) : onglets multiples, historique synchronisé,
comptes, saisie vocale, navigation « de lien en lien », téléchargements, mode privé, publication
Play Store.

## Les enjeux — ce qui fera réussir ou échouer OpenCTV

### 1. La navigation au D-pad (critique)
Le web est conçu pour la souris et le tactile. Si l'utilisateur ne peut pas atteindre un bouton,
fermer une popup ou faire défiler une page, **le produit a échoué**, quel que soit le reste.
- Le curseur doit être fluide (accélération sur appui long, pas de saccade), visible sur tout fond,
  et convertir OK en vrai événement de clic (`MotionEvent` down/up) au point visé.
- **Le focus ne doit jamais se perdre** : à tout moment, un élément est focalisé et visible. Un
  écran où l'appui sur une flèche ne fait rien est un bug bloquant.
- La touche **Retour** a une sémantique claire et prévisible : fermer le menu ouvert → annuler le
  chargement en attente (la page d'avant n'a pas bougé) → reculer dans l'historique de la page → revenir
  à l'accueil → quitter. Jamais quitter l'app par surprise.
- Bascule claire entre « mode curseur » (dans la page) et « mode interface » (barre d'adresse, menus).

### 2. L'interface à 10 pieds (« 10-foot UI »)
- Marges de sécurité (overscan) d'environ 5 % sur les bords ; rien d'important collé au bord.
- Textes grands et contrastés, état focalisé **évident** (agrandissement, contour, couleur).
- Utiliser **Compose for TV** (`androidx.tv:tv-material`) pour les composants focalisables.
- Le design est un objectif à part entière : le navigateur actuel est « horrible », c'est la raison
  du projet.

### 3. Vie privée — non négociable
- **Aucun SDK d'analytics, de crash reporting tiers, de publicité.** Aucune donnée ne sort de la TV
  hormis les requêtes de navigation de l'utilisateur, le téléchargement des listes de filtres et les vérifications de
  Safe Browsing ci-dessous.
- **Moteur WebView** (code de Google, pas le nôtre) : ses statistiques d'usage sont refusées par le manifeste
  (`android.webkit.WebView.MetricsOptOut`). Ses rapports de plantage, qu'une app ne peut pas couper, ne partent que si
  « Utilisation et diagnostics » est activé dans les réglages Google de la TV : c'est là qu'on les désactive.
- **Safe Browsing** (activé si disponible) est la seule exception vers un tiers : le moteur vérifie les adresses visitées
  auprès de Google pour bloquer hameçonnage et logiciels malveillants. L'app ne choisit ni ne voit ce qui est transmis (le
  moteur et les services Google Play de la TV en décident). Exception assumée : la protection vaut son coût. L'écran
  d'alerte ne propose jamais d'envoyer un rapport à Google (`onSafeBrowsingHit`).
- **Limite connue : l'en-tête `X-Requested-With`.** Le moteur envoie le nom du paquet (`com.openctv.browser`) à tous les
  sites et tiers, à chaque requête. Pour une app aussi rare, c'est un indice qui aide à relier les visites d'un site à
  l'autre. Aucune API stable d'`androidx.webkit` 1.17.1 ne le retire : sa suppression, un temps prévue par Google, a été
  annulée. Le remplacer par une valeur neutre (`Profile.addCustomHeader`) n'est pas fait : l'effet sur les requêtes entre
  domaines (CORS) n'est pas mesuré. À revoir quand `Profile.addHeaderInterceptor`, expérimental, sera stable.
- **Vidéos protégées (DRM)** : refusées tant que l'utilisateur n'a pas dit oui au site qui demande. Une fois autorisé, ce site
  reçoit un identifiant lié à la TV, et le module DRM d'Android (Widevine) peut contacter le serveur de certification de Google.
- **Mots de passe HTTP** (box, NAS) : jamais écrits sur la TV, ni dans l'historique, les journaux ou l'état sauvegardé, ni confiés
  au clavier ou au remplissage automatique ; oubliés à la fermeture de l'app.
- Pas de compte, pas de cloud. Les favoris restent sur l'appareil.
- Toute nouvelle dépendance réseau ou tierce doit être justifiée sous cet angle.

### 4. Sécurité de la WebView
Une WebView mal configurée est une faille. Par défaut :
- `allowFileAccess = false`, `allowContentAccess = false`, pas d'accès fichier depuis les URL `file://`.
- **Aucun `addJavascriptInterface`** exposé aux pages web.
- **JavaScript injecté : deux exceptions étroites**, toutes deux dans `core/webview/`, à échec silencieux et sans rien lire de la
  page (sauf un oui/non : « la vidéo a été atteinte ») : les commandes média constantes, et le **masquage des bandeaux de
  cookies** (script constant qui n'ajoute qu'un `<style>` avec des règles `display: none !important`). Les sélecteurs viennent uniquement de la liste
  « EasyList Cookie » téléchargée en HTTPS, validés par une liste blanche stricte (rien de `{ } ; @ \ < url( expression`,
  longueur bornée) puis encodés en JSON, jamais lus dans la page. Page principale http/https seulement ; rien si le
  bloqueur est coupé (globalement ou pour le site) ou si « Bandeaux de cookies » l'est. Détail : `conventions.md`.
- Erreurs SSL (`onReceivedSslError`) : **`cancel()` par défaut**. `proceed()` est autorisé **uniquement** pour
  la page principale (jamais une sous-ressource), si l'utilisateur a explicitement accordé, sur un écran
  d'avertissement, une exception pour **cet hôte exact et l'empreinte SHA-256 de ce certificat** : un autre
  certificat pour le même hôte redéclenche l'avertissement. Exception de session (en mémoire, oubliée à la fermeture de
  l'app même si Android garde son processus) ou mémorisée sur la TV (jamais envoyée ailleurs), retirable dans
  Réglages › Exceptions de sécurité.
- Pages **HTTP** (non chiffrées) : jamais affichées sans avertissement. Une page principale en `http://` (saisie,
  lien, redirection, page de démarrage, favori) affiche un écran d'avertissement ; elle ne s'affiche qu'après
  « Afficher la page » (session) ou une exception HTTP mémorisée pour l'hôte exact. Le trafic en clair est
  autorisé au niveau de l'app (`usesCleartextTraffic`) **uniquement** parce que cet avertissement le garde ; le
  client HTTP de l'app (listes de filtres) reste en HTTPS seulement.
- Une page affichée par exception est signalée dans la barre d'outils (« Non sécurisé », « Certificat non vérifié »).
- Contenu mixte bloqué (`MIXED_CONTENT_NEVER_ALLOW`), Safe Browsing activé si disponible.
- Permissions demandées par les pages (caméra, micro, MIDI, localisation) : toujours refusées, sans question.
- **Vidéo protégée (DRM)** : refusée par défaut. Page et lecteur en HTTPS : un panneau nomme le site exact qui demande (celui du
  lecteur, s'il est intégré à un autre site) et propose de refuser (choix focalisé, comme Retour), d'autoriser jusqu'à la
  fermeture de l'app, ou de s'en souvenir sur la TV (retirable dans Réglages › Exceptions de sécurité). Après un refus, la page
  ne peut plus poser la question tant que l'utilisateur ne l'actualise pas ou n'en ouvre pas une autre lui-même.
- **Page protégée par un mot de passe HTTP** (box, NAS, intranet) : un panneau nomme l'hôte et demande nom d'utilisateur et mot
  de passe ; il prévient si la page est en HTTP. Seul l'hôte de la page peut demander, jamais une ressource d'un autre site.
  Refusé pour une image ou un script, il n'est plus demandé tant que l'utilisateur n'actualise pas ou n'ouvre pas une page lui-même.
- **Formulaire déjà envoyé** : OpenCTV ne le renvoie jamais, même quand l'utilisateur actualise la page ; un message le dit.
- Seuls les schémas `http`/`https` sont chargés ; les autres (`intent:`, `market:`…) sont filtrés. Seule exception : un
  **cadre** de la page peut afficher un contenu `blob:` ou `data:` fabriqué par la page (lecteur, aperçu), jamais la page
  principale.
- Un fichier (PDF, archive) ou un lien vers une autre application n'ouvre rien et ne télécharge rien : un message le dit.
- **Service workers** : mêmes verrous (pas d'accès fichier ni contenu) et même bloqueur que les pages.

### 5. Performance sur un matériel de TV
La TV cible a un SoC MediaTek modeste et peu de RAM.
- `shouldInterceptRequest` est appelé **pour chaque requête**, sur un thread de fond : la décision
  « bloquer / laisser passer » doit être quasi instantanée (structures précompilées en mémoire,
  recherche par domaine en O(1)), sans I/O ni allocation lourde par requête.
- Les listes de filtres sont téléchargées et compilées **hors** du chemin de navigation, puis mises
  en cache ; le premier lancement doit fonctionner même sans liste. Une page ouverte au démarrage (page de démarrage, ou
  page restaurée après la mort du processus) attend les listes en cache, 300 ms au plus ; l'accueil ne les attend jamais.
- Le masquage des bandeaux de cookies ajoute un script à chaque page : il reste borné (quelques dizaines de Ko), les
  règles génériques de la liste étant réduites aux plus utiles à sa compilation.
- Une seule WebView vivante pour le MVP ; libérer proprement ses ressources (`onPause`, `destroy`).

### 6. Vidéo plein écran
Les sites vidéo (YouTube web, replays) passent en plein écran via `WebChromeClient.onShowCustomView`.
Il faut le gérer, sinon la vidéo reste coincée dans la page. Retour quitte le plein écran. OK et Lecture/Pause y agissent aussi
quand le lecteur vient d'un autre site (vidéo intégrée à un article).

### 7. Nom et marque
« Chrome » est une marque de Google : ne pas l'utiliser dans le nom affiché, les icônes ou les
textes de l'app. Le nom est **OpenCTV**, sans développer l'acronyme dans l'interface.

## Appareil de test

| | |
|---|---|
| Modèle | TCL Smart TV Pro (`G08_4K_GB`), Google TV |
| OS | Android 14 (API 34), SoC MediaTek |
| Accès | ADB réseau : `adb connect 192.168.1.112:5555` (autorisation déjà acceptée sur la TV). L'adresse dépend du réseau : la relire dans les réglages de la TV si elle ne répond pas |
| Moteur | Android System WebView (`com.google.android.webview`) |

Simuler la télécommande :
```bash
adb -s 192.168.1.112:5555 shell input keyevent KEYCODE_DPAD_UP      # DOWN / LEFT / RIGHT
adb -s 192.168.1.112:5555 shell input keyevent KEYCODE_DPAD_CENTER  # OK
adb -s 192.168.1.112:5555 shell input keyevent KEYCODE_BACK
adb -s 192.168.1.112:5555 exec-out screencap -p > /tmp/openctv.png
```

Les builds et installs restent à la main de l'utilisateur (sauf l'agent `qa`, quand il est lancé).

## Critère de réussite global

> L'utilisateur ouvre OpenCTV, cherche un site, s'y rend, clique sur un bouton, fait défiler la page,
> regarde une vidéo en plein écran, ajoute le site en favori et revient à l'accueil — **uniquement à
> la télécommande, sans jamais être bloqué, et sans voir de publicité.**
