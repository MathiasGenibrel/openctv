# Code Conventions

## Contract-Based Repository Pattern

Forme de `BookmarksImpl` (Room), réduite à une lecture et une écriture :

```kotlin
// domain/ : le contrat, seul importé par les autres features
interface BookmarksContract {
    /** `Loading` une fois à l'abonnement, un `Success` à chaque changement, un `Error` terminal si le stockage échoue. */
    fun getBookmarks(): Flow<Resource<List<Bookmark>>>

    suspend fun remove(url: String): Resource<Unit>
}

// data/ : l'implémentation
class BookmarksImpl(private val dao: BookmarkDao, private val dispatchers: DispatcherProvider) : BookmarksContract {
    // La table est observée, pas lue une seule fois : l'écran suit les ajouts et les retraits.
    override fun getBookmarks(): Flow<Resource<List<Bookmark>>> = flow {
        emit(Resource.Loading)
        emitAll(
            dao.observeAll()
                .map<List<BookmarkEntity>, Resource<List<Bookmark>>> { stored -> Resource.Success(stored.map { it.toDomain() }) }
                .catch { emit(Resource.Error(it.message)) }
                .flowOn(dispatchers.io),
        )
    }

    // `resourceOf` (core/storage) : un échec devient `Resource.Error`, l'annulation passe. Jamais de `catch (e: Exception)` nu.
    override suspend fun remove(url: String): Resource<Unit> = withContext(dispatchers.io) { resourceOf { dao.delete(url) } }
}

// di/ : le module Koin de la feature
single<BookmarksContract> { BookmarksImpl(dao = get(), dispatchers = get()) }
```

Un stockage DataStore ne suit pas cette forme de lecture : voir « Stockage local ».

## Error Handling
- Erreurs réseau/stockage capturées dans le repository → `Resource.Error(message)`
- Les ViewModels réagissent aux états `Resource`, ne catchent jamais d'exceptions directement
- L'UI affiche toujours un `Resource.Error` : Dialog ou écran **focalisable** et fermable avec Retour s'il y a un choix à
  faire ; sinon (écriture refusée) une `OpenCtvSnackbar` ou un texte **non focalisable**, le focus reste où il est
- Saisie refusée dans un panneau défilant : le message remplace le libellé au-dessus du champ, jamais sous le dernier élément
  focalisable (rien n'y ferait défiler : il peut rester hors de l'écran)
- Une lecture en échec n'est jamais présentée comme une liste vide : l'écran dit que la donnée est illisible (Réglages :
  exceptions de sécurité, zooms par site)

## Stockage local
- Un seul chemin, `core/storage` : fichier de préférences déclaré par `localPreferences(nom)`, ensemble de chaînes par
  `DataStoreStringSetStore(dataStore, clé)`, lecture par `asResourceState` (ou `asResource`), écriture par `resourceOf`. Pas de
  `preferencesDataStore` direct ni de `catch { emit(Error) }` sur un DataStore : `catch` termine le flux, et la valeur
  resterait en erreur jusqu'au redémarrage de l'app.
- Lecture en échec : `Resource.Error` tout de suite (le démarrage attend la fin de `Loading`), puis nouvel essai après 1 s,
  2 s… 10 s au plus. Fichier corrompu : valeurs vides. **Exceptions de sécurité illisibles ou perdues = aucune exception** :
  l'avertissement revient, jamais l'inverse.
- Noms de fichiers, clés et codecs sont le format déjà enregistré sur les TV : ne pas les changer. `StoredPreferencesTest` les
  relit en toutes lettres, avec les modules de l'app ; tout nouveau fichier ou réglage s'y ajoute. Même règle pour la base
  (`openctv.db`, `DatabaseModuleTest`) : le nom Reach ne s'y applique pas.
- Réglages : `SettingsPreferencesCodec.encodeChanges` n'écrit que ce qui change, un défaut n'est jamais stocké comme un choix.
  Une valeur stockée est relue sans repasser par les règles de saisie (`StartPage.fromInput`).

## State Management
- Repository, valeur que d'autres lisent aussi sans attendre (réglages, exceptions de sécurité, zooms, modes de navigation) :
  `StateFlow<Resource<T>>`, `Loading` jusqu'à la première lecture (`asResourceState`).
- Repository, liste observée par un écran (favoris, historique, recherches récentes) : `Flow<Resource<T>>`.
- ViewModel : `StateFlow` d'un état d'écran (`SettingsUiState`, `HistoryUiState`, `SearchUiState`, `BrowserMenuState`), où les
  `Resource` sont déjà traduites pour la vue ; `HomeViewModel.favorites` expose la sienne telle quelle. Effet ponctuel
  (naviguer, quitter) : `Flow` tiré d'un `Channel` (`HomeEvent`, `SearchEvent`, `BrowserCommand`).
- Les composables collectent via `collectAsStateWithLifecycle()`
- Aucune logique métier dans les composables — déléguer au ViewModel

## Spécifique TV
- Composants focalisables : **Compose for TV** (`androidx.tv:tv-material`), état focalisé toujours visible.
- Chaque écran déclare son focus initial (`FocusRequester`) : à l'ouverture, un élément est focalisé.
- La touche Retour est gérée explicitement (`BackHandler`) selon la sémantique du brief produit.
- **Jamais `focusProperties { canFocus = true }`** (ni `canFocus = <booléen>` qui peut valoir `true`) sur un
  conteneur : ces propriétés s'appliquent au premier `focusTarget` en dessous, y compris ceux, non focalisables
  par défaut, de `verticalScroll`, `Lazy*` et `focusGroup()`, qui deviennent alors focalisables. Or Compose
  traduit Retour en `FocusDirection.Exit` *avant* l'`OnBackPressedDispatcher` : le focus monte vers ce
  conteneur invisible, la touche est consommée, le `BackHandler` n'est pas appelé et plus rien n'est focalisé
  à l'écran. Pour retirer le focus : `if (désactivé) canFocus = false`. Pour une surcouche modale (panneau,
  menu, saisie) : `Modifier.focusTrap()` sur la surcouche (`SidePanelOverlay` pour un panneau latéral, `ModalDialog` pour un dialogue centré),
  plutôt que de désactiver l'écran dessous.
- Retrait dans une liste : l'élément à focaliser est une règle testée, jamais un calcul écrit dans le composable
  (`indexAfterRemoval`, `core/designsystem` ; `HistoryFocus.afterRemoving` pour l'Historique).
- **Champ de saisie d'un panneau** : `DpadTextField` (`core/designsystem`), jamais un `BasicTextField` nu. En lecture seule tant
  qu'il est seulement focalisé, OK ouvre le clavier (et le rouvre si Retour l'a fermé), Haut et Bas en sortent toujours, Gauche et
  Droite aux deux bouts du texte (`fieldExitOf`, partagé avec la recherche). Identifiants : `FieldPrivacy.Private` ou `Masked`,
  tenus par `remember` seulement, jamais `rememberSaveable`.
- **Surcouche qui s'ouvre sans l'utilisateur** (question de la page) : `ignoresOpeningKey` (le OK en cours n'y répond pas), clavier
  refermé à l'ouverture, focus initial sur le choix qui n'engage à rien.
- Pas de dépendance au tactile (`android.hardware.touchscreen` non requis dans le manifest).
- **Veille** : `MainActivity` pose `FLAG_KEEP_SCREEN_ON` sur sa fenêtre, seul endroit qui le décide (accueil, menus, pages,
  vidéo) : l'économiseur d'écran de la TV ne démarre jamais tant que Reach est affiché. Pas de `WakeLock` ni de
  `keepScreenOn` par écran.
- **Changement de configuration** (télécommande ou clavier Bluetooth qui se reconnecte, langue, densité) : déclaré dans
  `configChanges`, il ne recrée pas `MainActivity` et la page survit. Rien ne doit donc compter sur une recréation : une
  valeur gardée par `remember` qui dépend de la langue ou de la densité a `LocalConfiguration` ou `LocalDensity` pour clé.
  Exception voulue : la taille du texte de la TV (`fontScale`), que le moteur ne lit qu'à la création de la WebView ; elle
  recrée l'activité, et la page est rechargée à la bonne taille.
- **Mort du processus** (TV à court de RAM, app en arrière-plan) : la page affichée est rouverte (`Destination.urlToReopen`,
  adresse tenue à part de `destination`, qui est la clé de la portée de ViewModels). L'historique de Retour et les exceptions
  de session sont perdus : une page HTTP non mémorisée réaffiche son avertissement.

## WebView
- La `WebView` n'est créée **que** par la fabrique de `core/webview/`, qui applique les réglages de
  sécurité du brief produit. Aucune feature ne modifie `WebSettings` directement. Seule exception, dans
  `core/webview/` : l'instance temporaire de `WebViewDataCleaner.clearCache` (le cache HTTP n'est atteignable que par
  une instance), créée sur le thread principal, jamais chargée ni affichée, détruite aussitôt (`finally`).
- **Hauteur de la WebView** : la fabrique lui pose `layoutParams` `MATCH_PARENT` × `MATCH_PARENT`, jamais `WRAP_CONTENT`.
  Le moteur lit les `layoutParams` (pas la mesure exacte de `pageZoomLayout`) : en `WRAP_CONTENT` il force une hauteur de
  mise en page nulle (`100vh` = 0, `html { height: 100% }` = 0, `visualViewport.scale` ≈ 1,14), et les sites à hauteur
  d'écran n'affichent que leur en-tête. Tout parent qui rattache la WebView doit conserver ces `layoutParams`.
- **Effacement des données** (`WebDataContract`) : `WebViewDataCleaner` reste un adaptateur mince (appels du moteur
  seulement) ; l'orchestration (catégories indépendantes, échecs listés, effacement non annulable une fois lancé)
  vit dans `ClearBrowsingData`, testé en JUnit. « Cookies et données de sites » = `WebStorageCompat.deleteBrowsingData`
  (`DELETE_BROWSING_DATA`), seule API qui efface aussi service workers et Cache Storage ; elle vide aussi le cache HTTP.
  Moteur trop ancien : repli sur `WebStorage.deleteAllData`, qui les laisse, et le résultat
  (`SiteDataErasure.ServiceWorkersKept`) change le message affiché. **Ne jamais annoncer « effacé » ce qui reste.** Les
  choix par site (exceptions, zooms, mode éléments, bloqueur coupé) sont conservés, et la note de l'écran le dit.
- **À quelle page appartient une requête** : `RequestPage` (Kotlin pur, testé), jamais l'adresse d'`onPageStarted` seule. Le
  moteur poste `onPageStarted` sur le thread principal alors que les premières ressources sont déjà demandées sur un thread
  de fond : la page **demandée** fait foi pour les requêtes dont le `Referer` porte son hôte, la page affichée pour les
  autres. Le `Referer` seul ne suffit pas : pour une ressource d'un cadre ou d'une feuille de style tiers, c'est le tiers.
  Une page demandée qui ne viendra pas doit être oubliée (`onNavigationAbandoned`) : fichier, lien, certificat ou pop-up refusé,
  redirection vers HTTP, et **tout
  `stopLoading()`** (`PointerAwareWebView.onLoadingStopped`, câblé par la fabrique). Sinon une image protégée de son hôte passe pour
  elle, et la question du mot de passe revient sans fin.
- **Service workers** : hors de toute WebView, donc verrouillés à part et une seule fois par la fabrique
  (`ServiceWorkerControllerCompat`), avec le même bloqueur (`SecureServiceWorkerClient`). Le moteur ne dit pas quelle page
  ils servent : le site vient du `Referer`, sinon de la page affichée. Règle la plus sûre pour un site où l'utilisateur a
  coupé le bloqueur : la requête **passe** s'il est coupé pour l'un des deux, ou si aucun n'est connu (une publicité de trop
  plutôt qu'un site cassé).
- **Fichiers et liens vers une autre application** (`RefusedContent`) : rien n'est téléchargé ni lancé. Le moteur n'envoie
  ni page ni erreur pour un téléchargement : sans l'écouteur posé par la fabrique, le chargement ne finirait jamais.
  `PageSession.onContentRefused` garde ou rend la page affichée avec un message bref ; l'écran d'erreur ne sert que
  s'il n'y a aucune page où revenir. Une page qui tente seule d'ouvrir une application (sans geste) ne dit rien. Le moteur
  annonce toujours une redirection sans geste : `SecureWebViewClient` retient celui du lien cliqué au départ.
- **Pop-ups publicitaires** : la WebView n'a qu'une fenêtre (`setSupportMultipleWindows(false)`), un `window.open` remplace donc la
  page. `SecureWebViewClient` refuse la navigation de la page principale vers un **autre site** listé par une règle
  `||domaine^$popup` d'EasyList (2 535 règles et 28 exceptions fin 2026), si le bloqueur est actif pour le site de la page, avec un
  message bref. Index séparé : **jamais les règles de requêtes pour une page principale**, elles bloqueraient des liens voulus.
  Passent encore :
  - adresse saisie, favori, historique, et toute redirection : un pop-up qui transite par un domaine non listé s'ouvre ;
  - formulaire POST, que le moteur n'annonce pas ;
  - domaine absent de la liste, règles à chemin ou à joker (`/ads?$popup`), non lues.

  Refusé en trop : le moteur ne distingue pas un pop-up d'un lien ordinaire, donc un lien voulu vers un de ces domaines l'est aussi, et
  les exceptions à chemin ne sont pas lues (`ad.doubleclick.net/ddm/…`). L'utilisateur ouvre l'adresse par la barre, ou coupe le
  bloqueur pour le site.

  **Un pop-up refusé a déjà annulé la navigation en attente** : le moteur n'en garde qu'une et remplace la précédente avant
  d'appeler `shouldOverrideUrlLoading` (`FrameTreeNode::TakeNavigationRequest`). `PageSession.onAdPopupRefused` redemande
  donc le lien perdu (`PendingNavigation.urlToRelaunch`), **une seule fois** par adresse et
  seulement s'il a été **cliqué** ; une adresse saisie, un formulaire, un Retour ou une navigation lancée par la page n'est jamais
  redemandé, la page d'avant reste.

  **La relance ne doit jamais annuler la suite du clic** : la page ouvre souvent la publicité *avant* de suivre le nouveau lien. Elle
  part donc après `PageSession.RELAUNCH_DELAY` (150 ms), et `PageSession.onCommandDue` la revérifie quand la vue l'exécute (un ordre
  donné attend un tour de boucle) : autre lien, même lien redemandé par la page, formulaire, Retour ou avertissement l'annulent. Un
  second pop-up refusé avant son départ n'y change rien.
- **Formulaire** : actualiser une page issue d'un POST le renverrait (commande, message). `onFormResubmission` répond toujours
  « ne pas renvoyer », et un message le dit. `reload()` n'actualise donc pas toujours : ne jamais annoncer « page actualisée » à la
  demande, seulement quand la page est revenue (`PageRefresh`).
- **SSL** : `onReceivedSslError` annule (`cancel()`) par défaut. `proceed()` seulement si `SslErrorPolicy.shouldProceed`
  le décide : erreur de la **page principale**, et exception (`SiteException.Certificate`) accordée par l'utilisateur
  pour **cet hôte exact + cette empreinte SHA-256**. Jamais pour une sous-ressource, jamais sans empreinte lisible.
- **HTTP** : la page principale en `http://` est remplacée par un avertissement (`WebNavigationPolicy.navigationOf`,
  appliqué dans `PageSession.load` et dans `shouldOverrideUrlLoading`), sauf exception `SiteException.Http`. Chaque page
  principale affichée est **revérifiée** à `onPageStarted` / `onPageFinished` (`PageSecurityGuard.checkShownPage`) :
  historique, rechargement et POST ne passent pas par `shouldOverrideUrlLoading`. Cette vérification arrive après la réponse
  du serveur : `shouldInterceptRequest` répond donc à leur place par une page vide, pour qu'aucun formulaire ne parte en
  clair avant l'avertissement. Limite : une redirection 307/308 d'un POST vers `http://` ne repasse pas par là.
- **Décisions SSL retenues par le moteur** : après un `proceed()`, Chromium ne rappelle plus `onReceivedSslError` pour
  ce couple hôte + certificat, même dans une autre WebView. La fabrique appelle donc `clearSslPreferences()` à chaque
  création, et `PageSecurityGuard` retient les certificats acceptés (badge maintenu, rechargement si l'exception a été
  retirée). Toute logique de décision vit dans `PageSecurityGuard` (Kotlin pur, testé) ; `SecureWebViewClient` n'est
  que l'adaptateur Android.
- **Client HTTP de l'app** (`core/network`) : HTTPS seulement (`ConnectionSpec.MODERN_TLS`, pas de `CLEARTEXT`), car
  `usesCleartextTraffic="true"` (nécessaire à la WebView) l'autoriserait aussi.
- **Exceptions de sécurité** : `core/security` (`SecurityExceptionsContract`), hôte normalisé par `SiteHost` (hôte
  exact, `www.` conservé, strict : l'ambiguïté donne `null`, donc aucune exception possible). Session en mémoire
  (`clearSession()` quand l'utilisateur ferme l'app : le processus lui survit), mémorisées dans DataStore sur la TV.
  Ne jamais accorder une exception sans geste explicite de l'utilisateur.
- **Demandes de la page qui attendent l'utilisateur** (`EngineRequest`) : Android veut **une réponse et une seule** (une seconde
  lève une exception). La demande la garantit elle-même (`answerOnce`), et `PageQuestions` garantit qu'aucune n'est oubliée : page
  remplacée, en échec, moteur mort, WebView recréée ou écran quitté = refus (`closeAll`) ; retirée par le moteur
  (`onPermissionRequestCanceled`) = plus aucune réponse. Nouvelle demande du moteur : passer par là, jamais par un rappel gardé à la main.
- **Vidéo protégée (DRM)** : `PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID` seulement, demandée **seule** : `grant` ne sait pas
  accorder une partie d'une demande, un mélange avec la caméra ou le micro est donc refusé en bloc, sans question. Accordée
  à l'origine exacte (`request.origin`, port compris : `SiteException.ProtectedMedia.of`), page et cadre en HTTPS ; exception de
  session ou mémorisée, comme les autres. Refus retenu par `PageQuestions` jusqu'à une action de l'utilisateur (`load`, Actualiser),
  jamais effacé par une navigation de la page elle-même. Même règle pour le mot de passe d'une **ressource** (image, script) ; une
  page protégée, elle, le demande à chaque fois qu'on l'ouvre.
- **Mot de passe HTTP** (`onReceivedHttpAuthRequest`) : le moteur ne dit ni l'adresse ni le cadre, seulement l'hôte ;
  `RequestPage.pageAskingPassword` décide si c'est la page attendue, une ressource de la page affichée, ou un autre hôte (annulé
  sans question). Annuler la page attendue appelle `stopLoading()` **avant** `cancel()`, sinon le moteur affiche la réponse 401, souvent
  vide ; l'écran rend la page d'avant, ou l'erreur `PasswordRequired` s'il n'y en a pas. Une page qui menait d'elle-même à la page
  protégée (`location.href`, `<meta refresh>` : navigation sans geste, `NavigationOrigin.Page`) ne compte pas comme page d'avant :
  elle est souvent blanche, et Retour la saute. Le `realm`, texte choisi par le site, n'est jamais affiché.
  L'app ne garde aucun mot de passe, mais le moteur les retient tant que le processus vit et **aucune API ne les lui fait
  oublier** sans effacer aussi les cookies : `HttpAuthMemory` arrête donc le processus à la fermeture de l'app, seulement si un
  mot de passe a été donné. Ne pas retirer cet arrêt sans autre moyen de tenir la promesse affichée.
- **Navigation par éléments** (mode par site, `core/navmode`, défaut curseur) : **aucun JavaScript**. Le D-pad est traduit
  par `ElementKeys` (Kotlin pur, testé) en `KeyEvent` Tab / Maj+Tab / Entrée envoyés à la WebView
  (`core/webview/ElementKeyInjector`) ; la page dessine son propre contour (`:focus-visible`) et défile jusqu'à
  l'élément, **aucun style n'est injecté**. Seule cette traduction envoie des touches à la page, et seulement quand
  `BrowserViewModel.onElementKey` l'autorise : mode éléments, page affichée, ni surcouche ni mode interface ni erreur.
  Champ de saisie focalisé (`isTextFieldFocused`) : OK ouvre le clavier.
  Haut agit **au relâchement** : appui court = Maj+Tab, appui long (première répétition) = barre d'adresse, sans Maj+Tab.
  `PointerAwareWebView.focusSearch` renvoie la WebView elle-même : Tab après le dernier élément (`takeFocus` du moteur)
  ou une flèche non consommée par la page ne font jamais sortir le focus Android de la WebView ; seule l'app le déplace.
  Fin de page : `FocusWrap` (Kotlin pur) réinjecte **une fois** le Tab / Maj+Tab de l'utilisateur quand le moteur rend le
  focus dans les 400 ms (bouclage au premier / dernier élément) ; jamais pour sa propre réinjection, ni après une autre
  touche reçue par la vue (flèche au bord d'un champ), ni si la vue est détachée ou a perdu le focus entre-temps.
- **Clavier en mode éléments** : Tab / Maj+Tab qui arrive sur un champ **peut** ouvrir l'IME (Chromium appelle `showSoftInput` de
  lui-même ; on ne l'intercepte pas, `onCheckIsTextEditor` n'est pas surchargé). Retour ferme le clavier (le système) sans quitter
  la page ni reculer l'historique ; ensuite Haut/Bas/Gauche/Droite reprennent la navigation par éléments, même sur le champ qui
  a eu un clavier. OK sur un champ (re)ouvre le clavier (`showSoftKeyboard`). **Clavier affiché : c'est lui qui reçoit la croix**
  (relevé sur la TCL : l'IME passe avant l'app, qui n'est pas appelée) ; le curseur de texte se déplace avec les flèches ← →
  du clavier lui-même, et l'app n'a rien à faire (aucune règle « Gauche/Droite au champ », `ElementKeys` ne connaît pas
  l'état du clavier). **Une seule source** pour l'état de saisie : l'état d'IME du moteur (`WebView.isTextFieldFocused`,
  champ focalisé), cru seulement via `PageTextFocus`. Aucun JavaScript.
- **Focus après un écran d'erreur ou d'avertissement** : le bouton de l'écran détient le focus et ne le donne à personne en
  disparaissant. `rememberBrowserFocus` (`BrowserFocus.kt`, seul endroit qui déplace le focus du navigateur) traite la fin de
  `PageState.Error` comme la fermeture d'une surcouche (`AfterClosed`, un cadre plus tard : « Retour en sécurité », Retour,
  Réessayer) et rend le focus à la page ou à la barre.
  Filet : `FocusRescue` (`core/remote`, Kotlin pur, testé ; appelé par `MainActivity.dispatchKeyEvent` **après** la hiérarchie de
  vues, l'Activity ne fait que lui passer la touche) : si plus rien n'a le focus, une touche de la croix / de `RemoteKeyMap` rend
  le focus à la page et est rejouée une fois, **sauf OK / Entrée** (le focus rendu suffit : rejoué, il activerait un élément que l'utilisateur n'a pas visé) ; Recherche non prise est avalée (jamais l'assistant système). Jamais une touche
  système (Accueil, Retour, Volume, Muet, Alimentation, Assistant). L'écran s'y inscrit (`PageFocusRescuer`, via
  `LocalFocusRescue`) ; « plus rien n'a le focus » se lit par `onFocusChanged` sur la racine du navigateur, **sans**
  `focusGroup()` : `onFocusChanged` agrège déjà les focusTarget en dessous, et un focusTarget conteneur de plus serait
  exposé aux `focusProperties` d'un parent (voir la règle `canFocus` ci-dessus).
- **Focus rendu à la page** (`webView.requestFocus()`, `BrowserFocus`) : la fabrique pose `setNeedInitialFocus(false)`,
  sinon Chromium focalise le premier élément de la page (clavier ouvert sur un champ, saut de page, contour en (0,0)).
  Ne jamais le réactiver : le mode éléments n'en dépend pas (Tab part de l'élément courant, ou du premier).
- **Navigation en cours** (`PageSession` + `PendingNavigation`, `features/browser/domain`) : une navigation demandée
  n'est pas la page affichée. Tant que Chromium ne l'a pas validée (`onPageStarted`, envoyé à la validation, puis
  `onUrlChanged`), la WebView montre la page d'avant, intacte. Une seule règle : **`pageUrl` est l'adresse de ce que voit
  l'utilisateur** (la page visible, ou le voile / l'écran d'erreur qui la recouvre) ; cadenas, favori, zoom, mode et
  Actualiser en découlent.

  | Étape | Ce qu'on voit | `pageUrl` |
  |---|---|---|
  | Lien, formulaire, Précédent, Actualiser en attente | page d'avant + progression (`Loading`, `isPageShown`) | page d'avant |
  | Adresse saisie en attente | voile « Chargement de… » | adresse saisie |
  | Retour depuis une page en échec, en attente | voile « Chargement de… » | page où l'on recule, si elle est connue |
  | Précédent depuis un avertissement, en attente | page d'avant, que l'avertissement recouvrait | page d'avant |
  | Validée | nouvelle page + progression | nouvelle page |
  | Arrêtée (Arrêter, Retour) ou abandonnée par le moteur | page d'avant ; sans page d'avant, écran d'erreur | page d'avant |
  | En erreur, avertissement | écran d'erreur | page en échec (Retour rend celle d'avant) |

  Ce que le moteur dit vraiment (sources de Chromium 100 à 143) :
  - `onPageFinished(url)` arrive aussi pour une adresse **abandonnée** (remplacée, arrêtée, 204, schéma refusé) : on ne charge
    et n'enregistre que la fin de la page affichée (`isSameAddress`). Il ne termine **jamais** une navigation en attente :
    lors d'un double OK ou d'un second Retour, celui de la demande remplacée arrive après l'annonce de la nouvelle ;
  - une navigation lancée par la page **sans geste** est ignorée tant qu'une adresse ouverte par l'app (`loadUrl`) ou une page de
    l'historique est attendue ; toute autre demande remplace celle en attente, même si l'app la refuse ensuite ;
  - **100 %** n'est jamais annoncé tant qu'une navigation attend, donc lui seul en marque l'arrêt (204, schéma refusé, Arrêter, et
    téléchargement, qui ne donne rien d'autre). L'annonce passe par une file d'attente : `SecureWebChromeClient` relit
    `WebView.getProgress()`, qui vaut 100 si plus rien ne charge (certaines versions finissent sur « 10 % ») et 10 si une autre
    navigation attend déjà (100 % en retard de la précédente). Un lien à relancer ignore le 100 % qui arrive avant que
    la relance soit remise au moteur ;
  - `shouldOverrideUrlLoading` (`onNavigationRequested`) annonce liens et redirections, pas `loadUrl`, l'historique, un
    rechargement ni un formulaire POST : ceux-là se voient à la progression. Un formulaire se reconnaît ensuite à sa requête
    (`shouldInterceptRequest`, thread de fond → `onFormSent`) : le lien qu'il remplace est oublié. Un `pushState` annonce lui
    aussi 10 % puis 100 % aussitôt, d'où les 300 ms d'attente avant de l'afficher ;
  - **un titre n'est annoncé que s'il change** : rien après Actualiser, ni après Précédent vers une page de même titre.
    `SecureWebViewClient` le relit donc au premier rendu et à la fin de la page (nom du favori, historique).

  Retour pendant l'attente arrête la navigation (`BackAction.CancelLoading`), sauf si elle vient elle-même de Retour : il recule
  encore.
- **Dernière page** (« Reprendre la dernière page », `LastPageRecorder`) : une page chargée est mémorisée tout de suite ; une
  adresse changée sans chargement (site monopage) l'est après 2 s sans autre changement, ou dès que l'écran est quitté.
- **Mort du moteur de rendu** (`onRenderProcessGone` : plantage, ou RAM reprise par Android) : `SecureWebViewClient` renvoie
  toujours `true`, sinon toute l'app se ferme. La WebView est alors inutilisable (`PointerAwareWebView.isRendererGone`) :
  `BrowserViewModel.webViewGeneration` change et `BrowserScreen` en crée une neuve, l'ancienne étant retirée puis détruite.
  Tout ce qui tient la WebView l'a donc pour clé (`remember`, effets, `key(webView)` autour de l'`AndroidView`), et tout
  nouvel appel direct à la WebView vérifie `isRendererGone` : la vue morte reste en place jusqu'à la composition suivante,
  c'est-à-dire jusqu'à la reprise de l'app si elle est en pause ou en arrière-plan (`webViewGeneration` n'est lu qu'à l'état
  `RESUMED` : une WebView créée pendant la pause manquerait `onPause` et tournerait hors écran). Suite décidée par
  `PageSession.onRendererGone` :
  1. page affichée : écran d'erreur (`LoadErrorCause.RendererGone`), **jamais de rechargement automatique** (boucle sur une
     page trop lourde) ; elle ne revient que sur Réessayer. L'historique est perdu avec la WebView : Retour quitte le navigateur ;
  2. app en pause ou en arrière-plan (dès `ON_PAUSE`, où le moteur perd sa priorité), ou de retour depuis moins de 3 s (une
     app gelée n'apprend la mort qu'à son réveil) : la page se recharge d'elle-même, une seule fois par retour ;
  3. écran d'erreur ou d'avertissement déjà affiché : il reste ; Retour depuis un avertissement recharge la page qu'il recouvrait.

  C'est ce qui permet à la fabrique `setRendererPriorityPolicy(IMPORTANT, waivedWhenNotVisible = true)` : le moteur d'une page
  non visible (`View.INVISIBLE` sous une erreur compris) peut être tué avant l'app. Ne pas retirer l'un sans l'autre.
- **App plus affichée** (`ON_STOP`, `PointerAwareWebView.onAppHidden`) : médias en pause, son coupé (`setAudioMuted`, seul à
  atteindre le lecteur d'un cadre d'un autre site) et `pauseTimers()`. `onPause()` seul laisse le son et le réseau de la page
  continuer sous une autre application. `pauseTimers()` vaut pour tout le processus : `onAppShown` suit toujours, même pour une
  WebView morte ou quittée hors écran, sinon la suivante naîtrait figée.
- **Défilement**, sans JavaScript. **Bord du curseur** (`PointerAwareWebView.scrollByOnScreen`) : la page d'abord (`scrollBy`) ;
  dans un sens où elle ne défile pas (application web à hauteur d'écran, carrousel) ou plus, un événement de molette
  (`sendWheel`) fait défiler la zone interne sous le pointeur. **Chaîne ±** (`scrollOneScreen`) : toujours la molette, donc la
  zone sous le pointeur, sinon la page. Point visé ramené dans la moitié centrale sur l'axe du défilement : au bord, le
  pointeur est souvent sur un en-tête fixe. Ce que le moteur ne dit pas est déduit par `InnerScroll` (Kotlin pur, testé) :
  - page verrouillée derrière une fenêtre modale (`body { overflow: hidden }`) : elle annonce pouvoir défiler, mais le moteur la
    remet à sa place à chaque image ;
  - zone qui peut encore remonter : pixels envoyés vers le bas, corrigés par le signal de fin de course (`overScrollBy`). Chromium
    garde la molette sur la même zone tant que le point visé ne bouge pas : il est décalé de 14 dp toutes les 200 ms, sinon un
    appui continu n'atteint jamais ce signal. Signal absent sur une page en `overscroll-behavior: contain | none` ou qui bloque la
    molette : la barre d'adresse y tarde d'autant que l'appui a dépassé le bas.
  Limite : une zone que la page a défilée d'elle-même (messagerie ouverte en bas) ne se remonte qu'à Chaîne + ; « Haut »
  maintenu ouvre la barre.
- Toute API WebView récente passe par `WebViewFeature.isFeatureSupported(...)` (androidx.webkit).
- `evaluateJavascript` autorisé pour **deux usages seulement**, tous deux dans `core/webview/`, à échec silencieux, jamais de
  JavaScript persistant ni d'`addJavascriptInterface`. Le résultat est ignoré, sauf **un booléen** (point 1) :
  1. commandes média constantes sur la vidéo de la page, en plein écran **comme hors plein écran** (`MediaCommand` :
     lecture/pause, lecture, pause, saut ±10 s ; déclenchées par les touches média de la télécommande,
     `core/remote/RemoteKeyMap`) : ensemble fermé de scripts constants, aucune donnée de la page ou de l'utilisateur
     concaténée. **Seule valeur lue d'une page** : le script dit s'il a atteint une vidéo, comparé à `true` exactement
     (`MediaCommand.isVideoReached`). S'il n'en a atteint aucune en plein écran (lecteur dans le cadre d'un autre site), OK, Lecture
     et Pause deviennent un tap natif au centre du lecteur (`tapCenter`) ; un saut y reste sans effet.
     Sans risque parce que ce booléen ne choisit qu'entre rien et ce tap : une page qui ment n'obtient que le clic que l'utilisateur
     demandait déjà sur elle. Ne jamais lire autre chose, ni décider autre chose avec lui ;
     Même famille, sans résultat lu : `PauseAllMediaScript`, quand l'app quitte l'écran ;
  2. **masquage des bandeaux de cookies** (`CosmeticStyleScript`, liste « EasyList Cookie », réglage « Bandeaux de
     cookies ») : un **modèle de script constant** qui n'ajoute qu'un élément `<style>` et y insère, par
     `CSSStyleSheet.insertRule` (une règle par appel, donc rien ne « sort » de sa règle ; non bloqué par une CSP
     `style-src`), des règles `sélecteur { display: none !important }`. Les sélecteurs viennent **uniquement** de la liste
     compilée (jamais de la page ni de l'utilisateur), passent la liste blanche de `CosmeticSelector` (revérifiée à la
     construction du script), et sont insérés comme tableau JSON de chaînes, jamais concaténés au code. Aucune donnée
     lue dans la page (hors `document.head` pour y rattacher le `<style>`), résultat ignoré. Page principale
     http/https seulement, page que le garde a laissé s'afficher, une fois par page (`onPageCommitVisible`, sinon
     `onPageFinished`) ; jamais pour une page en échec ou sous avertissement (HTTP, certificat), même si le moteur y
     affiche sa page d'erreur. Ces décisions vivent dans `CosmeticStyleGate` (Kotlin pur, testé) ; `SecureWebViewClient`
     n'en est que l'adaptateur. Rien si le bloqueur est coupé (globalement ou pour le site) ou si « Bandeaux de cookies » l'est.
     `addDocumentStartJavaScript` n'est **pas** utilisé : les règles dépendent de l'hôte, il faudrait enregistrer un
     script par hôte (asynchrone, sur le thread principal, en course avec la navigation) ou embarquer toute la liste
     dans un script qui la trie dans la page. Le script est donc préparé hors du thread principal (à la requête de la
     page principale) pour l'hôte exact, puis évalué à son premier rendu. S'il n'y avait rien à masquer à la requête (liste
     encore en chargement au démarrage), il est recalculé au rendu, puis à la fin de la page, en mémoire.
- **Liste blanche des sélecteurs cosmétiques** (`CosmeticSelector.isSafe`, appliquée au parsing **et** à la
  construction du script) : caractères `A-Za-z0-9 _-.#>+~*:[]()="'^$|,` seulement ; 256 caractères au plus ; refus de
  `{ } ; @ \ < / !`, des non ASCII, de `url(`, `expression`, `javascript`, `import`, des pseudo-éléments, des
  pseudo-classes hors `not/is/where/has/nth-*/first-child/last-child/…` et de toute parenthèse hors de celles-ci, des
  crochets/parenthèses/guillemets mal appariés, et des sélecteurs qui masquent toute la page (`*`, `html`, `body`,
  `head`, `:root`). Une règle dont un sélecteur est refusé est ignorée en entier.
- **Budget du script cosmétique** (performance TV : il est analysé et ses règles compilées dans chaque page) : tableau de
  sélecteurs de 40 000 caractères au plus par page (`CosmeticStyleScript.MaxTotalChars`, script de ~40 Ko au plus contre
  ~320 Ko pour la liste générique entière), règles du site d'abord. Les règles génériques (~15 000 dans la liste, presque
  toutes propres à un site) sont réduites **une fois, à la compilation de la liste**, à 32 000 caractères
  (`GenericCosmeticBudget`, ~1 800 sélecteurs, ~32 Ko) par ordre d'impact : `#id`/`.classe` des plateformes de
  consentement connues, puis noms de bandeau génériques (`#cookie-banner`), puis autres `#id`/`.classe`, puis le reste
  (attributs, combinateurs, pseudo-classes, plus coûteux pour le moteur CSS). Par page, seules les règles du site sont
  encodées : l'encodage des génériques est mis en cache, la préparation dans `shouldInterceptRequest` reste de l'ordre
  de la dizaine de microsecondes.

## Touches de la télécommande
- Table unique : `core/remote/RemoteKeyMap` (Kotlin pur, testée). Ajuster une touche = changer cette table. Toute touche
  absente (Accueil, Retour, Volume, Muet, Alimentation, source, Réglages, Guide, touches d'applis, croix) n'est jamais
  interceptée : **ne jamais y ajouter une touche système** (Assistant `KEYCODE_ASSIST` en est une : le système l'ouvre).
- Touches relevées sur la TCL : la télécommande BT `BT_RC833_U1` (`Vendor_0417_Product_0304.kl`) émet Chaîne ±, les touches
  média (dont `MEDIA_STOP`, traité comme Pause), Recherche, Menu, Page ±, ZOOM_IN/OUT. Info et les chiffres viennent de
  l'IR / d'un périphérique virtuel de la TCL (non confirmés sur la BT). Ne pas supposer qu'une télécommande les émet.
- Traduction unique d'une touche Compose : `KeyEvent.dispatchRemoteAction` (`core/remote`), appelée par l'accueil et par
  `BrowserKeys` ; `onPreviewKeyEvent` ne fait que déléguer. Le plein écran (vue Android hors Compose) lit la même table
  via `FullscreenKeys`.
- Aiguillage : `BrowserViewModel.onRemoteAction` / `HomeViewModel.onRemoteAction`. Sous une surcouche (saisie, menu,
  historique, question de la page, plein écran) rien n'est consommé ; le premier appui d'un HUD masqué ne fait que le réafficher
  (`onRemoteKey`, avant l'aiguillage). En navigation par éléments, seule la barre d'une page visible qui charge encore est à
  masquer, et le premier appui agit toujours (`BrowserHud.isRevealKeySwallowed`) : le contour de focus est resté visible.
- **Champ de saisie de la page** : `onPreviewKeyEvent` passe avant la WebView. Quand un champ éditable de la page a le
  focus (`WebView.isTextFieldFocused`, `core/webview` : état d'IME du moteur, sans JavaScript), chiffres, Recherche et
  Chaîne/Page ± lui reviennent (`RemoteAction.yieldsToPageTextField`) ; média et Info gardent leur rôle.
  Cet état d'IME n'est cru que via `PageTextFocus` (lu par `PageSession.isAwaitingText`, seule lecture pour ces
  touches et le mode éléments) : jamais sous une erreur, et **périmé** après une erreur ou un avertissement jusqu'au
  prochain geste sur la page (nouvelle page, OK du curseur, Tab/OK du mode éléments).

## Testing — JUnit 4 + MockK + Turbine + Truth
Style Gherkin obligatoire, dans le **nom de la méthode** (pas de fichier `.feature`) :

```kotlin
@Test
fun `Given wikipedia org is bookmarked When the user adds www wikipedia org Then nothing is inserted`() = runTest {
    // Given
    coEvery { dao.getAll() } returns listOf(BookmarkEntity("https://wikipedia.org", "Wikipedia", now))

    // When
    val result = repository().add("https://www.wikipedia.org/", "wikipedia.org")

    // Then
    assertThat(result).isEqualTo(Resource.Success(Unit))
    coVerify(exactly = 0) { dao.insert(any()) }
}
```

Flux : Turbine (`repository().getBookmarks().test { assertThat(awaitItem()).isEqualTo(Resource.Loading) … }`). Le Given est
vraiment mis en place : un `mockk(relaxed = true)` non configuré répond quand même, et le test peut passer sans rien vérifier. Un
faux utile à plusieurs tests a son fichier (`FakeStringSetStore`, `FakeHistory`, `FakeBookmarks`) : le réutiliser.

On teste des **comportements utilisateur** et **règles métier** : résolution saisie → URL ou recherche,
décision du bloqueur (domaine bloqué, sous-domaine, exception par site), parsing des listes de filtres,
déplacement du curseur (bords, accélération, défilement), sémantique de la touche Retour, mapping
entités → domaine, états `Resource`. Pas chaque fonction.

## Dates & temps
- `java.time` : `Instant` pour les horodatages (pas `System.currentTimeMillis()`),
  `LocalDate` pour la logique calendaire.

## Lisibilité
- SRP : nommer chaque booléen intermédiaire, pas de condition composée inline.

## Textes
- Les textes de l'app sont en français (`values/` seulement). Pluriels : **`appPluralStringResource`** (`core/designsystem`),
  jamais `pluralStringResource`, qui accorde selon la langue de la TV (« 0 bloquées » sur une TV en anglais).

## UI Components
- Simples et réutilisables, pas de sur-spécialisation
- Prévisualisation avec `@Preview` (device TV : `@Preview(device = Devices.TV_1080p)`)

## Dépendances
- Toute nouvelle dépendance doit être justifiée, alignée sur le catalogue de versions, et publiée
  depuis **au moins 10 jours** (protection supply-chain).
- **Interdit** : SDK d'analytics, de publicité, de crash reporting tiers (Firebase Analytics/Crashlytics,
  etc.) — voir le brief produit, section vie privée.
