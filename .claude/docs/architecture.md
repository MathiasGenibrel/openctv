# Architecture

## Organisation du code — feature folders

```
app/src/main/java/com/openctv/browser/
  core/                      # transverse : détail dans « Carte du code »
  features/
    <feature>/
      data/                  # <Feature>Impl, dao, entités, mappers, sources réseau
      domain/                # <Feature>Contract, modèles, règles et use cases
      ui/                    # écrans Compose, composants, <Feature>ViewModel
      di/                    # module Koin de la feature
```

### Règles
- Une **feature** = un dossier autonome, avec les seules couches dont elle a besoin : `home`, `browser` et `cursor` n'ont ni
  `data/` ni `di/`, `adblock` et `bookmarks` n'ont pas d'`ui/`.
- Le transverse (réseau, base, design system, utilitaires, DI racine) vit dans `core/`.
- **D'une autre feature, on n'importe que son `domain/`** (contrat, modèles), jamais `data/` ni `ui/` ; sinon, passer par
  `core/`. C'est pour cela que le contrat est dans `domain/`.
- Une tâche touche idéalement **un seul** dossier de feature.

## Repositories
Pattern contract obligatoire pour tout nouveau repository : interface `*Contract` dans `domain/`, `*Impl` dans `data/`,
câblés dans le module Koin de la feature. Dans `core/`, qui n'a pas ces sous-dossiers, les deux sont côte à côte (`core/zoom`,
`core/security`, `core/navmode`).

## Injection
`MainActivity` est la **racine de composition** : elle seule construit les ViewModels (`viewModel { … }` dans la portée de la
destination), avec les contrats qu'elle résout par Koin (`by inject()`). Les écrans reçoivent leur ViewModel en
paramètre ; hors de leur module `di/`, les features n'appellent jamais Koin (`KoinPlatform`, `get()`).

Exception : le `HomeViewModel` vit avec l'activité (l'accueil est la racine de la navigation) pour
mémoriser l'élément focalisé et le restaurer au retour (`HomeFocus`).

`OpenCtvApplication` démarre Koin puis résout deux objets, sans rien bloquer, pour que leurs lectures partent au plus tôt :
`PageStores` (réglages, exceptions, zooms et modes par site) et `AdBlockContract` (`start` : listes de filtres en cache).

Un oubli de câblage ne doit pas attendre la TV pour se voir : un ViewModel ou une fabrique n'a **pas de valeur par défaut
vide** pour un contrat (la compilation échoue ; les tests ont leur propre fabrique, `BrowserViewModelFactory.kt`), et
`AppModulesTest` résout, sur le vrai graphe Koin, chaque `by inject()` de `MainActivity`. Une lambda donnée à un ViewModel ne
capture pas l'activité (le ViewModel survit à sa recréation) : seulement des contrats, copiés dans des variables locales.

## Surcouches
Un écran qui doit rester vivant sous un autre (la page web sous la saisie d'adresse : WebView,
historique, défilement) ne change pas de destination : il affiche une **surcouche**. Son ViewModel en
expose l'état (`BrowserViewModel.layers` — pile `BrowserLayers` dont la couche la plus haute décide de
Retour via `backAction` —, `HomeViewModel.searchInput`) ; l'écran reçoit le
contenu de la surcouche en slot depuis `MainActivity` (aucune feature n'importe l'`ui/` d'une autre), qui met la saisie et
l'Historique dans une portée `ScopedViewModels` (ViewModel neuf à chaque ouverture). Le contenu se rend modal lui-même
(`Modifier.focusTrap()`) ; à sa fermeture, l'écran rend le focus à l'élément d'origine.

Une seule surcouche arrive sans que l'utilisateur l'ait ouverte : la **question de la page** (`BrowserLayers.pageQuestion` :
vidéo protégée, mot de passe HTTP). Elle est juste au-dessus de la page : sous un menu, une saisie ou l'historique déjà ouverts,
elle attend leur fermeture sans leur prendre le focus ; un plein écran vidéo se ferme pour elle. `PageQuestions`
(`features/browser/domain`, Kotlin pur) tient la file des demandes et garantit une réponse, et une seule, à chacune.

## Carte du code

Le brief produit (`.claude/docs/product.md`) donne le pourquoi de chaque brique.

| Emplacement | Contenu |
|---|---|
| `core/designsystem/` | Thème TV (couleurs, typo lisible à 3 m, marges d'overscan ≈ 5 %), composants focalisables réutilisables (Compose for TV), surcouches modales (`SidePanelOverlay`, `ModalDialog`), élément à focaliser après un retrait dans une liste (`indexAfterRemoval`, Kotlin pur) |
| `core/di/` | Module Koin racine (`appModule`) et liste de tous les modules (`appModules`) |
| `core/webview/` | Fabrique de la `WebView` **verrouillée** (réglages de sécurité centralisés), `WebViewClient`/`WebChromeClient` de base, gestion du plein écran vidéo, masquage des bandeaux de cookies (`CosmeticSelector` : liste blanche, `CosmeticStyleScript` : script constant et budget, `CosmeticStyleGate` : quand l'appliquer, Kotlin pur). Un seul endroit configure la WebView. Décisions de sécurité de la page principale (HTTP, SSL, page affichée) dans `PageSecurityGuard`, Kotlin pur. Page à laquelle appartient une requête : `RequestPage`, Kotlin pur. Service workers : `SecureServiceWorkerClient`. Demandes du moteur qui attendent l'utilisateur : `EngineRequest` (`ProtectedMediaRequest`, `HttpAuthRequest`), remontées par `WebPageListener` ; oubli des mots de passe HTTP à la fermeture : `HttpAuthMemory`. Effacement des données du moteur (cookies, stockage web, cache) : `WebDataContract` (`WebViewDataCleaner`), consommé par les Réglages. |
| `core/security/` | Exceptions de sécurité accordées par l'utilisateur (`SecurityExceptionsContract` : HTTP par hôte, certificat par hôte + empreinte SHA-256, vidéo protégée par origine), session en mémoire + DataStore local ; `SiteHost` (hôte exact, parseur strict). `WebAddress` : seule lecture d'une adresse **tapée** (barre d'adresse et page de démarrage). Des identifiants tapés (`admin:secret@nas.local`) sont retirés de l'adresse ; `withoutCredentials` les retire aussi d'une adresse suivie ou déjà stockée, avant tout affichage et toute écriture ; IPv6 entre crochets et point final (`nas.lan.`) : adresse |
| `core/storage/` | Brique unique des préférences DataStore : `localPreferences` (déclare un fichier, corrompu = remplacé par des valeurs vides), `StringSetStore` (ensemble d'hôtes ou d'entrées encodées), `asResource` / `asResourceState` (lecture, retentée après une erreur), `resourceOf` (écriture en `Resource`, Room compris). Règles : `conventions.md`, « Stockage local » |
| `core/zoom/` | Zoom des pages : niveaux (`PageZoom` : 100 % = 960 px, 75 %, 67 %, 50 % = 1920 px), zoom propre à un site (`PageZoomContract` : DataStore local, hôte exact `SiteHost`) et niveau effectif d'une page (`effectiveZoom` : zoom du site, sinon niveau par défaut de `Settings.pageZoom`). La mise en page zoomée de la WebView (`pageZoomLayout`) et l'échelle de la vue (`PointerAwareWebView.applyPageZoom`) sont dans `core/webview/` ; `PointerAwareWebView` est le seul endroit qui convertit les coordonnées de l'écran en coordonnées de la vue (`toViewCoordinate`, `scrollByOnScreen`) : le curseur ne parle qu'en pixels de l'écran. |
| `core/navigation/` | `Destination` (écran courant, hissé dans `MainActivity`, sauvegardé) et portée de ViewModels de chaque destination. `PageStores` : stockages lus avant d'ouvrir une page (réglages, exceptions, zooms, modes), dont la liste (`core/di/AppModule`) est aussi celle des préchargements de l'Application ; seule une page les attend (`Destination.isReady`), l'accueil s'affiche sans eux. |
| `core/history/` | `PageVisitsContract` : le navigateur y enregistre les pages affichées, sans connaître `features/history` qui l'implémente |
| `core/remote/` | Table unique des touches « confort » de la télécommande (`RemoteKeyMap` → `RemoteAction`, Kotlin pur) et leur traduction Compose (`dispatchRemoteAction`). Filet du focus `FocusRescue` (Kotlin pur) : une touche de la croix ou de `RemoteKeyMap` que personne n'a prise faute d'élément focalisé rend le focus à l'écran inscrit (`PageFocusRescuer`, le navigateur) et est rejouée (sauf OK / Entrée : le focus rendu suffit, jamais d'activation d'un élément non visé) ; `MainActivity.dispatchKeyEvent` n'en est que l'adaptateur. Dépend de `core/webview` (commandes média, sens de défilement), jamais l'inverse. |
| `core/navmode/` | Mode de navigation par site (`NavigationModeContract` : curseur par défaut, ou éléments à la Tab), hôtes exacts en mode éléments mémorisés dans DataStore ; `navigationModeOf(url, hôtes)` |
| `core/common/` | `Resource<T>`, dispatchers, utilitaires |
| `core/database/` | Base Room de l'app ; schémas versionnés dans `app/schemas/` (`exportSchema`), migrations dans `Migrations.kt` (`AllMigrations`, jamais destructives), vérifiées contre ces schémas par `MigrationSchemaTest` : toute nouvelle version de la base ajoute sa migration et commite son schéma |
| `core/network/` | Client OkHttp (listes de filtres uniquement), HTTPS seulement |
| `features/home/` | Écran d'accueil : grille de favoris, champ de recherche |
| `features/browser/` | Écran de navigation : WebView, barre d'outils, menu, plein écran vidéo, erreurs et avertissements de sécurité, touche Retour (`BrowserLayers`). `PageSession` (`domain/`) : la page ouverte et sa navigation ; `BrowserViewModel` : le reste (« Points d'attention »). La saisie d'adresse vient de `features/search` |
| `features/cursor/` | Curseur virtuel : état (position, vitesse, accélération), conversion OK → clic, défilement aux bords. Logique pure testable, indépendante de la WebView. |
| `features/search/` | Saisie d'adresse/recherche : résolution saisie → URL (`WebAddress`, `core/security`) ou recherche (`InputResolver`), suggestions locales (favoris + recherches récentes, DataStore), écran de saisie. Une adresse illisible qui peut contenir des identifiants est refusée (`ResolvedInput.Invalid`), jamais envoyée au moteur ni mémorisée |
| `features/bookmarks/` | Favoris : stockage Room, ajout/retrait. L'adresse est stockée et ouverte telle quelle (fragment et `/` final compris), sans ses identifiants éventuels (`utilisateur:motdepasse@`) ; `BookmarkUrl.key` ne sert qu'à comparer : `www.`, `http`/`https`, `/` final et ancre ignorés, mais une route d'application (`#/films`, `#!/films`) est une autre page. Une seule bascule, `BrowserViewModel.toggleBookmark`, pour la barre et le menu |
| `features/history/` | Historique : Room (table `history_entries`, migration 1→2 dans `core/database/Migrations.kt`, jamais destructive), règles pures (`HistoryPolicy` : fusion des doublons consécutifs, 90 jours / 1 000 entrées ; `groupByDay`), visites écrites dans l'ordre, une transaction par visite (`HistoryDao.recordVisit`), élagage après une nouvelle entrée seulement, écran Historique (destination depuis l'accueil, surcouche du navigateur depuis son menu). Une page rouverte depuis la destination Historique y ramène à Retour, sur son entrée (`Destination.Browser.returnTo`) ; « Accueil » mène toujours à l'accueil. « Tout effacer » = `ClearBrowsingData.clearHistory` (Réglages), injecté par `MainActivity` : entrées **et** dernière page mémorisée ; depuis la surcouche, la page restée ouverte n'est plus enregistrée jusqu'à la prochaine navigation (`BrowserViewModel.forgetOpenPage`) |
| `features/settings/` | Préférences (`SettingsContract`, DataStore, `SettingsPreferencesCodec`) : `settings` est un `StateFlow`, `current` se lit sans attendre, même depuis `shouldInterceptRequest`. `domain/` lu par `adblock`, `browser`, `home` et `search`. Page de démarrage (`StartPage`, `launchUrl`), effacement des données (`ClearBrowsingData`). Écran : `SettingsScreen` (liste, gestes réunis dans `SettingsActions`), un fichier par panneau qui a son propre contenu (`StartPagePanel`, `PageZoomPanel`…), morceaux communs dans `PanelParts` |
| `features/adblock/` | Téléchargement et compilation des listes (`FilterListId` : EasyList, EasyList Cookie), moteur de décision bloquer/laisser passer, activation par site (`setEnabledForSite` rend la main quand le moteur l'applique : la page peut être rechargée). Règles `$popup` dans un index à part (`CompiledFilters.popupRulesFor`), consulté seulement quand la page mène à un autre site. Cache lu au démarrage de l'application (`start`), réseau seulement au premier plan (`refreshIfStale`, lancé par `MainActivity` à chaque `STARTED`) : listes périmées (4 jours), absentes, vides ou illisibles, elles seules ; après un échec, trois nouveaux essais espacés (30 s, 2 min, 10 min), puis rien jusqu'au prochain retour. Jamais de `WorkManager`. Règles cosmétiques de la liste cookies (`CosmeticRuleParser` → `CosmeticFilters`, index par domaine ; règles génériques réduites par `GenericCosmeticBudget`) exposées à `core/webview` par `CosmeticSelectionSource` (`CookieBannerSelectionSource`). |

Points d'attention :
- `features/browser` consomme le curseur et le bloqueur via leurs contrats exposés dans `core/` ou
  leur `domain/`, jamais en important leurs classes `ui/` ou `data/`.
- `BrowserViewModel` est ce que voit l'écran : il aiguille les touches, tient les surcouches, le HUD, la barre et les choix par
  site (favori, zoom, mode). `PageSession` (Kotlin pur) tient la page : adresse, état, historique, navigation en attente, page en
  échec, certificats, moteur mort, visites. Une règle sur ce que le moteur annonce va dans `PageSession` ; une règle sur une touche
  ou une couche, dans le ViewModel. Tout cet état reste dans une classe : chaque événement du moteur se lit avec le reste.
  `PageSession` ne connaît pas le ViewModel, qui lui donne la file des ordres (`send` → `BrowserCommand`), les messages brefs
  (`TimedMessage`), les questions de la page (`PageQuestions`) et le repli des options d'un avertissement. Le ViewModel reste le
  `WebPageListener` donné à la WebView et lui transmet chaque événement, un par un.
- Mode éléments : `BrowserViewModel.navigationMode` (suit la page, donc le mode mémorisé est réappliqué à chaque page de l'hôte)
  masque le curseur (`BrowserHud.isCursorVisible`) et donne le D-pad à la page (`BrowserHud.isElementsActive`, seule
  condition d'envoi de touches) ; `features/cursor` n'est pas modifié, sa session devient inactive et rend les touches. La traduction D-pad → Tab / Maj+Tab / Entrée est `ElementKeys` (`features/browser/domain`), jamais de JavaScript.
  Un Tab qui arrive sur un champ peut ouvrir le clavier (le moteur l'ouvre de lui-même, sans interception) : Retour le ferme
  (le système), puis les flèches changent d'élément. Tant que le clavier est affiché, c'est lui qui reçoit la croix (l'IME passe
  avant l'app, qui n'est pas appelée) ; `ElementKeys` n'a donc aucun cas particulier pour la saisie.
- Le moteur de décision du bloqueur est appelé depuis `shouldInterceptRequest` (thread de fond, une
  fois par requête) : il doit être synchrone, sans I/O, et préchargé en mémoire.
- La logique du curseur (calcul de position, bords, accélération) est du Kotlin pur, testée en JUnit ;
  seul l'injection des `MotionEvent` dépend d'Android.
