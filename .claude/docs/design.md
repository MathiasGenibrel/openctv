# Design — Reach (M3 Expressive, Compose for TV)

> Source : maquette Figma « OpenCTV », page « 🖥️ Écrans TV », section **Écrans TV · 960 × 540 dp**
> (https://www.figma.com/design/fw3KJASBVjD9esgrunMqeK/OpenCTV?node-id=6-405), rangée en six sous-sections : Accueil et
> recherche `6-5324`, Navigation `6-5325`, Menu et zoom `93:1436`, Sécurité `89-899`, Historique `94:2415`, Réglages
> `6-5326`. Curseur : page « ✨ Motion · curseur ». Anciens menus et notes : page « 🗄️ Explorations ». Construite avec le
> *Material 3 Design Kit*. Les agents n'ont pas accès à Figma : ce fichier fait foi pour les valeurs.
> La maquette s'appelle encore « OpenCTV » ; le produit s'appelle **Reach**.

## Unités
- Les écrans sont conçus en **dp Compose for TV** : un écran 1080p = **960 × 540 dp**. Les composants M3
  gardent leur taille native (bouton 40–56 dp, icône 24 dp…).
- Marges d'overscan : **48 dp** horizontal, **27 dp** vertical (≈ 5 %).

## Couleurs — schéma M3 **Dark** (baseline)
| Rôle | Hex | Rôle | Hex |
|---|---|---|---|
| primary | `#D0BCFF` | onPrimary | `#381E72` |
| primaryContainer | `#4F378B` | onPrimaryContainer | `#EADDFF` |
| secondary | `#CCC2DC` | onSecondary | `#332D41` |
| secondaryContainer | `#4A4458` | onSecondaryContainer | `#E8DEF8` |
| tertiary | `#EFB8C8` | onTertiary | `#492532` |
| tertiaryContainer | `#633B48` | onTertiaryContainer | `#FFD8E4` |
| error | `#F2B8B5` | onError | `#601410` |
| errorContainer | `#8C1D18` (*valeur M3 standard, absente du Figma*) | onErrorContainer | `#F9DEDC` (*idem*) |
| surface | `#141218` | onSurface | `#E6E0E9` |
| onSurfaceVariant | `#CAC4D0` | outline | `#938F99` |
| outlineVariant | `#49454F` | inverseSurface | `#E6E0E9` |
| inverseOnSurface | `#322F35` | inversePrimary | `#6750A4` |
| surfaceContainerLowest | `#0F0D13` (*M3 standard*) | surfaceContainerLow | `#1D1B20` |
| surfaceContainer | `#211F26` | surfaceContainerHigh | `#2B2930` |
| surfaceContainerHighest | `#36343B` | scrim | `#000000` (utilisé à 45–60 %) |

## Formes (corner)
Extra-small 4 · Small 8 · Medium 12 · Large 16 · Large-increased 20 · Extra-large 28 · Full (pilule).
- Tuiles, panneaux, cartes : **Extra-large 28** ; groupes de listes / menu : **Large 16** ; barre de
  recherche, toolbar, champ d'adresse, boutons : **Full**.
- Formes Expressive (monogrammes, illustrations, curseur) : cookie 9 et 12 pointes, clover 4, sunny 8,
  burst 12, soft burst 8–10, pentagone arrondi, arche (haut 28 / bas 8), pilule. Utiliser `MaterialShapes`
  (material3 1.5) / `androidx.graphics.shapes.RoundedPolygon`.

## Typographie (Roboto, échelle M3, en sp)
| Style | Taille / interligne | Graisse (emphasized) |
|---|---|---|
| displayLarge | 57 / 64 (tracking −0.25) | Regular (Medium) |
| displayMedium | 45 / 52 | Regular (Medium) |
| displaySmall | 36 / 44 | Regular (**Medium** — titre « Où va-t-on ce soir ? », « Réglages ») |
| headlineLarge | 32 / 40 | Regular (Medium) |
| headlineMedium | 28 / 36 | Regular (Medium — titres d'erreur) |
| headlineSmall | 24 / 32 | Regular (Medium — titres de panneau, monogrammes) |
| titleLarge | 22 / 28 | Regular (Medium — « Favoris ») |
| titleMedium | 16 / 24 (0.15) | Medium |
| labelLarge | 14 / 20 (0.1) | Medium (SemiBold) |
| labelMedium | 12 / 16 (0.5) | Medium |
| labelSmall | 11 / 16 (0.5) | Medium |
| bodyLarge | 16 / 24 (0.5) | Regular |
| bodyMedium | 14 / 20 (0.25) | Regular |
| bodySmall | 12 / 16 (0.4) | Regular |

Code : displaySmall, headlineMedium, headlineSmall et titleLarge ne servent qu'aux titres et monogrammes ; `OpenCtvTypography`
les définit donc directement en Medium. Texte secondaire d'une ligne de liste (valeur, radio, case) : bodyMedium partout.

## Focus
- Indicateur M3 : contour **3 dp `secondary`**, à l'extérieur de l'élément (offset 2 dp), forme qui suit
  celle de l'élément. Ne jamais le rogner (pas de clip sur les parents).
  Code : surface `tv-material` (Surface, Button, Card…) → `border = …Defaults.border(focusedBorder =
  focusRingBorder(shape))`, qui suit l'agrandissement au focus ; autre élément → `Modifier.focusRing(shape)`.
  Exception : bouton icône focalisé dès la composition de son écran (bouton retour de l'Historique, ouvert depuis
  l'accueil) → `OpenCtvIconButton(isRingFromFocus = true)` : anneau `focusRing` lu sur le focus réel (la surface
  tv-material peut manquer l'événement de focus et ne pas se dessiner focalisée), sans anneau de surface ni
  agrandissement au focus (il recouvrirait l'écart de 2 dp). Ce bouton ne grossit donc pas, contrairement aux autres.
- Champ de saisie d'un panneau (`DpadTextField` : page de démarrage, connexion) : anneau `secondary` comme un bouton.
- Champ de saisie (Recherche) : son bord sert d'indicateur, 3 dp `primary` quand le champ lui-même a le focus, 1 dp
  `outlineVariant` sinon (focus sur Retour, la croix ou une suggestion) : un seul élément paraît focalisé à la fois.
- Tuile de favori focalisée : fond `primaryContainer`, textes `onPrimaryContainer`, monogramme qui se
  transforme en cercle `primary` (morph, spring default spatial), élévation légère.
- Bouton / FAB focalisé : variante Focused M3 + indicateur.

## Motion (springs M3 Expressive, masse 1)
- fast spatial : amortissement 0.6, raideur 800 · default spatial : 0.8 / 380 · slow spatial : 0.8 / 200
- fast effects : 1.0 / 3800 · default effects : 1.0 / 1600
- HUD : sortie 200 ms (emphasized accelerate), entrée 250 ms (emphasized decelerate).

## Logo — Reach
Une planète au centre d'un anneau incliné. Composant Figma `Reach/Logo` `101:6312` ; le nom fait partie du dessin (Outfit
SemiBold vectorisée) : aucune police embarquée. Tracés convertis tels quels en VectorDrawable ; le curseur garde sa forme.

| Usage | Node | Drawable | Couleurs |
|---|---|---|---|
| Bannière du lanceur, 320 × 180 dp | `101:6334` | `banner` | symbole et nom `#EADDFF` sur `#4F378B` |
| Icône de l'app, 108 × 108 dp | `101:6339` | `ic_launcher` | symbole `#EADDFF` sur `#4F378B` |
| Écran de démarrage, 108 × 108 dp | `101:6343` | `ic_splash` | symbole `primary`, sur le fond de la fenêtre (`surface`) |
| En-tête de l'accueil et écran d'attente de l'app (sous l'indicateur), 149 × 36 dp | `101:6312` | `ic_lockup` | `primary` |

## Écrans (node Figma → contenu)
- **Accueil** `6-406` : en-tête (verrouillage Reach 149 × 36 dp `primary`, symbole + nom, cf. « Logo » ; « Dev » titleLarge à sa droite en debug ;
  icônes tonales Historique et Réglages), titre displaySmall-emph « Où va-t-on ce soir ? », barre de recherche pleine
  largeur 56 dp (icône recherche, placeholder « Rechercher sur DuckDuckGo ou saisir une adresse », icône
  clavier) **focalisée à l'ouverture**, section « Favoris » + badge du nombre, grille 4 colonnes de tuiles
  204 × 96 dp (fond `surfaceContainer`, monogramme 56 dp coloré en container primary/secondary/tertiary,
  nom titleMedium, domaine bodySmall `onSurfaceVariant`), tuile « Ajouter » en pointillés `outlineVariant`
  avec FAB secondaryContainer, aide télécommande (D-pad / OK / Retour) en bas. Nom = titre de la page, sur une ligne, coupé par une
  ellipse. Le domaine laisse place à la page (« /@arte », « :8080 ») quand un autre favori a le même domaine, ou quand le nom est
  déjà ce domaine ; trop long, il est coupé **au début**.
  États : **Focus favori** `6-3846`, **Empty** `6-3962` (illustration soft burst `tertiaryContainer`,
  « Aucun favori pour l'instant », Extended FAB `primary` « Ajouter un favori » focalisé).
- **Réglages** `6-5651` : colonne gauche (bouton retour tonal, displaySmall « Réglages », texte « Tout reste
  sur cette TV : aucun compte, aucune donnée envoyée. »), liste groupée à droite (groupes
  `surfaceContainer` Large 16) : Page de démarrage · Moteur de recherche | Masquer l'interface · Vitesse du
  curseur | Bloqueur de pubs (switch) · Listes de filtres. Chaque item : icône, libellé + valeur, chevron.
- **Réglages / Page de démarrage** `6-5821` : panneau latéral droit 380 dp (`surfaceContainerHigh`,
  Extra-large), radios : Écran d'accueil Reach (Par défaut) · Reprendre la dernière page · Un site
  précis (valeur) ; puces « Depuis vos favoris » (titre sur une ligne, ellipse).
- **Réglages / Moteur de recherche** `6-5331` (ouverte depuis Réglages) : radios DuckDuckGo (Par défaut), Google, Bing, Qwant (Sans
  pistage), Ecosia, Brave Search (Sans pistage).
- **Navigation / Mode interface** `6-2872` : toolbar flottante **Vibrant** (`primaryContainer`, Full) en
  haut : Précédent, Suivant, Actualiser, champ d'adresse (`surfaceContainer`, Full, cadenas + domaine,
  « OK pour modifier ») focalisé, Favori, Menu ; snackbar d'aide en bas. Hôte trop long : coupé **au début**
  (« …session.exemple.com »), jamais à la fin, qui est le domaine réel (hameçonnage) ; de même en tête du menu.
- **Navigation / Mode curseur** `6-2899` : page seule + curseur + snackbar « Mode curseur : OK pour
  cliquer · Retour pour la page précédente » + puce « Maintenir Haut : barre d'adresse ».
- **Navigation / Loading** `6-4421` : toolbar (Actualiser → Arrêter), barre de progression **ondulée**
  (vague **immobile**, `waveSpeed = 0.dp` : animée, elle redessine l'écran à chaque image) sous la toolbar, LoadingIndicator
  M3 avec conteneur au centre + « Chargement de <site>… ». Lien suivi depuis une page visible : toolbar et progression seules,
  au-dessus de la page. Elles se masquent avec le reste de l'interface, même si la page ne finit jamais de charger.
- **Navigation / Error** `6-4952` : illustration cookie 12, headlineMedium « Impossible d'atteindre
  <site> », texte, boutons « Réessayer » (filled, focalisé) et « Accueil » (tonal). Même écran quand le moteur de rendu
  s'arrête : « La page a cessé de fonctionner », « Elle est sans doute trop lourde pour la TV. Réessayez, ou revenez à l'accueil. »
- **Sécurité / HTTP — Avertissement** `89-900` : même structure que l'erreur (toolbar, illustration soft burst /
  cookie 12 de 80 dp `tertiaryContainer` + icône **`no_encryption`** 40 dp `onTertiaryContainer`), **pastille de gravité** `tertiaryContainer` /
  `onTertiaryContainer` (icône `warning` 18 dp, « Connexion non chiffrée (HTTP) »), headlineMedium « Cette page n'est
  pas chiffrée », bodyLarge, puis « Retour en sécurité » (filled, **focalisé**) et « Options avancées » (text +
  chevron `expand_more`). `89-1266` **options avancées** : l'illustration disparaît (tient dans 540 dp) ; panneau
  `surfaceContainer` Large 720 dp : bodyMedium, ligne case à cocher (`check_box` / `check_box_outline_blank`,
  « Toujours autoriser <hôte> en HTTP sur cette TV »), bouton outline « Afficher la page (non sécurisé) » avec icône `no_encryption` en tête (18 dp, 8 dp d'écart). Le
  focus va sur la case à l'ouverture, revient sur « Options avancées » à la fermeture.
- **Sécurité / Certificat invalide — Avertissement** `89-1684` : pastille `error` / `onError` (icône `gpp_bad`,
  « Danger · certificat de sécurité invalide »), titre « Ce site n'est peut-être pas celui qu'il prétend être »,
  illustration `gpp_bad` 40 dp `onError` sur `error` (cookie 12) ; carte `surfaceContainer` Medium « Cause » + « Émis pour · valide jusqu'au » : libellé `onSurface` (labelLarge), valeur bodyMedium — **Cause en `error`**, autres valeurs en `onSurfaceVariant`. `89-1771` options : explication
  (réseau local vs site public), case « Faire confiance à ce certificat pour <hôte> » (« S'il change,
  l'avertissement reviendra »), bouton outline en `error` (texte, contour, icône) « Continuer malgré tout (dangereux) » avec icône `warning` en tête.
- **Sécurité / Barre** `89-1887` (HTTP autorisé : « Non sécurisé », `tertiary`, icône `no_encryption`) et
  `89-1950` (certificat de confiance : « Certificat non vérifié », `error`, icône `gpp_bad`) **remplace** le
  cadenas (icône seule, à gauche du domaine) et le libellé coloré remplace « OK pour modifier » (à droite), + snackbar d'information à l'ouverture.
  Code : la paire icône + couleur d'accent (HTTP : `no_encryption` `tertiary` ; certificat : `gpp_bad` `error`) vient
  d'une source unique, `core/designsystem/InsecurityMark`, partagée par la barre, l'illustration d'avertissement et
  Réglages › Exceptions de sécurité.
- **Réglages / Exceptions de sécurité** `89-2013` : ligne « Exceptions de sécurité » (nombre) → panneau latéral
  380 dp listant hôte, type (HTTP / certificat + empreinte abrégée / « Vidéos protégées (DRM) autorisées », icône
  `smart_display` dans la couleur de la ligne : pas un danger) ; OK retire l'exception (le focus passe à la
  ligne suivante, au bouton Fermer s'il n'en reste plus) ; icône de tête `no_encryption` `tertiary` (HTTP) ou
  `gpp_bad` `error` (certificat), icône de fin `delete` ; Retour : panneau → Réglages.
- **Pop-up publicitaire refusé** : la page reste telle quelle, snackbar « Page publicitaire bloquée : <site> ». Un lien cliqué en
  même temps s'ouvre quand même.
- **Actualiser une page issue d'un formulaire** : la page reste telle quelle, snackbar « Page non actualisée : elle vient d'un
  formulaire, qui serait envoyé une seconde fois. »
- **Navigation / Question de la page** (hors Figma, même dialogue que « Historique / Confirmation ») : scrim 60 % + panneau
  `surfaceContainerHigh` Extra-large 28, 480 dp, titre headlineSmall, texte bodyMedium. Hôte entier, coupé aux points.
  - **Vidéo protégée** (centré) : « Autoriser la vidéo protégée ? », le site qui demande (et la page qui l'affiche, s'ils diffèrent),
    la portée de chaque choix ; boutons empilés « Refuser » (filled, **focalisé**), « Autoriser cette fois » et « Toujours autoriser
    sur cette TV » (tonal). Refus : snackbar « Vidéo protégée refusée pour <hôte>. Actualisez la page pour choisir de nouveau. »
  - **Connexion** (calé en haut, le clavier couvre le bas) : « Connexion à <hôte> », explication, remplacée par « Nom d'utilisateur
    ou mot de passe refusé par le site. » en `error` après un refus ; en HTTP, « le mot de passe part en clair » en `tertiary` ;
    champs `surfaceContainerHighest` Medium « Nom d'utilisateur » (**focalisé**, ou le mot de passe si le nom est déjà connu) et
    « Mot de passe » masqué, « OK pour saisir » quand ils sont vides ; « Annuler » (texte) et « Se connecter » (filled) à droite.
    Annulé sans page où revenir, ou depuis une page qui menait d'elle-même à la page protégée : écran d'erreur « Cette page
    demande un mot de passe », « Réessayer » focalisé.
- **Navigation / Plein écran** `6-6283` : page seule (HUD masqué) — note `6-6294` (Explorations).
- **Menu navigateur** `94:2416` (remplace `6-3518`, dans Explorations) : panneau latéral droit, scrim, groupes **Vibrant**
  (`tertiaryContainer`, Large 16) : [Bloqueur de pubs (switch, « 12 requêtes bloquées sur ce site »), Ajouter aux
  favoris, Zoom de la page → « 100 % » (icône `zoom_in`), Navigation → « Curseur » / « Éléments » (icône
  `keyboard_tab`)] [Accueil, Historique (icône `history`)] ; « Retour pour fermer le menu ». « Actualiser la page »
  (dans la barre), « Moteur de recherche » et « Vitesse du curseur » (dans Réglages) n'y sont plus : le menu tient en
  540 dp **sans défiler** (colonne défilable gardée en filet de sécurité). Dimensions réelles (`ListGroupDensity.Compact`) :
  zone sûre 486 dp − marge verticale du panneau 2 × 16 = 454 dp ; en-tête 56 (titre + site sur une ligne) ; groupe 1 =
  4 + 64 (Bloqueur, deux lignes) + 2 + 64 (Favoris, deux lignes) + 2 + 48 (Zoom, valeur en fin de ligne) + 2 + 48
  (Navigation) + 4 = 238 ; 8 d'écart ; groupe 2 = 4 + 48 + 2 + 48 + 4 = 106 ; marge de colonne 8 (anneau de focus) ;
  aide 20 ⇒ 436 dp. Compteur du bloqueur raccourci pour tenir sur une ligne à côté de l'interrupteur : « 12 bloquées sur
  ce site » (0 et 1 au singulier). Bloqueur : OK le coupe ou le remet pour le site, le menu se ferme et la page se recharge,
  snackbar « Bloqueur désactivé pour <site> » / « Bloqueur activé pour <site> », complétée par « · page actualisée » quand la page
  est revenue, ou par « · page non actualisée, elle vient d'un formulaire ».
  Navigation : OK bascule le mode pour le site ouvert (mémorisé), le menu se ferme, snackbar
  « Navigation par éléments pour <hôte> » / « Navigation au curseur pour <hôte> ».
- **Zoom des pages**, section « Menu et zoom » `93:1436` (sous-menu `93:1650`, rendus `93:2058` / `93:2162`,
  confirmation) ; Réglages `93:1769` dans la section « Réglages » ; ancien menu `93:1437` et note `93:2372` dans
  Explorations. Niveaux : **100 % · 960 px (défaut)**, 75 % · 1280 px, 67 % ·
  1440 px, 50 % · 1920 px « comme un écran de PC » : largeur vue par la page (`window.innerWidth`) = 960 / zoom
  (la TV affiche en 1080p avec un pixel ratio de 2). Choisi **site par site** (hôte exact), mémorisé sur la TV.
  - **Menu / Zoom de la page** : sous-menu (même panneau que « Moteur de recherche »), titre « Zoom de la page »,
    sous-titre « Mémorisé pour <hôte> », radios (libellé + largeur, « Par défaut » en texte de fin sur le niveau
    des Réglages), note « Le niveau « Par défaut » suit Réglages › Zoom des pages. Un autre niveau est mémorisé
    pour ce site uniquement. », aide « OK pour choisir · Retour pour revenir au menu ». Choisir un niveau
    l'applique tout de suite (sans recharger), ferme le menu et affiche le snackbar « Zoom 50 % mémorisé pour
    <hôte> » ; choisir le niveau par défaut retire le zoom du site (« Zoom 100 % (par défaut) pour <hôte> »).
  - **Réglages / Zoom des pages** : ligne dans le 2e groupe après « Vitesse du curseur » (icône `zoom_in`,
    valeur « 100 % · 960 px »), panneau latéral 380 dp (comme « Page de démarrage ») : « Taille des sites web par
    défaut », les 4 radios, puis « Sites avec leur propre zoom · OK pour le retirer » et une puce
    (`hôte · niveau`) par site ; OK sur une puce retire le zoom du site (le focus passe à la puce suivante, au
    niveau choisi s'il n'en reste plus).
  - Seule la page change de taille : barre, menus, curseur et clavier gardent la leur ; le curseur garde sa
    position à l'écran.
- **Navigation, historique & données** : Mode éléments dans la section « Navigation », Historique dans « Historique »
  `94:2415`, Réglages et effacement des données dans « Réglages » ; note `95:3779` dans Explorations :
  - **Mode éléments** `95:2598` : page seule, pas de curseur ; l'élément focalisé porte le contour de focus **dessiné par
    la page** (`:focus-visible` du site, aucun style injecté) ; barre basse : snackbar « Mode éléments : Haut/Bas pour
    changer d'élément · OK pour activer » + puce « Maintenir Haut : barre d'adresse ». Haut/Gauche = élément
    précédent (Maj+Tab), Bas/Droite = suivant (Tab), OK = Entrée.
  - **Historique** `95:2623` : même structure que Réglages — colonne gauche (bouton retour tonal, displaySmall
    « Historique », « Pages visitées sur cette TV. Rien n'est envoyé ailleurs. », bouton outline `error` « Tout
    effacer » (icône `delete_sweep`), aide en bas « OK : ouvrir · Droite : retirer de l'historique ») ; liste à droite :
    libellé de jour (« Aujourd'hui », « Hier », puis date) en `onSurfaceVariant`, groupe `surfaceContainer` Large 16 par
    jour ; ligne : icône `language`, titre (label), « domaine · HH:mm » (supporting), icône de fin `delete`
    focalisable (Droite depuis la ligne). Focus initial : première entrée.
  - **Historique / Empty** `95:2779` : illustration soft burst `tertiaryContainer` 120 dp + icône `history`,
    « Aucune page visitée », « Les sites que vous ouvrez sur cette TV apparaîtront ici. » ; pas de « Tout effacer » ;
    focus sur le bouton retour ; aide « Retour pour revenir à l'accueil ».
  - **Historique / Confirmation** `95:2843` : scrim + dialogue `surfaceContainerHigh` Extra-large 28, 420 dp, titre
    headlineSmall « Effacer tout l'historique ? », bodyMedium « Les N pages visitées sur cette TV seront retirées.
    Favoris, réglages et cookies sont conservés. », boutons texte « Annuler » (**focalisé**) et « Effacer » (`error`).
  - **Réglages** `95:2988` (liste défilée) : 2e groupe + « Zoom des pages » ; 3e groupe : Bloqueur de pubs (switch),
    **Bandeaux de cookies** (switch, icône `cookie`, « Masqués · vous refusez par défaut », activé par défaut), Listes
    de filtres (« EasyList, EasyList Cookie · il y a N jours ») ; 4e groupe : Exceptions de sécurité (icône `lock`),
    **Effacer les données de navigation** (icône `delete_sweep`, « Historique, recherches, cookies, cache »).
  - **Réglages / Effacer les données** `95:3271` : panneau latéral 380 dp, titre « Effacer les données », sous-titre
    « Sur cette TV uniquement », cases (`check_box` / `check_box_outline_blank`, `primary`) cochées par défaut :
    Historique (« N pages »), Recherches récentes (« N recherches »), Cookies et données de sites (« Vous serez
    déconnecté des sites · vide aussi le cache »), Cache (« Images et fichiers temporaires ») ; note « Favoris, réglages et
    choix par site sont conservés, avec le nom de ces sites : exceptions de sécurité, zoom, navigation par éléments,
    bloqueur coupé. » ; bouton outline `error` « Effacer les données » (icône `delete_sweep`) ;
    aide « OK pour cocher · Retour pour revenir aux réglages ». Focus initial : première case.
  - **Confirmation** `95:3593` : snackbar « Données de navigation effacées », focus rendu à la ligne des Réglages. Moteur trop
    ancien pour effacer les service workers : le message dit ce qui reste.
- **Recherche / Saisie** `6-3725` : barre (retour, texte saisi, effacer) bord `primary` quand le champ a le focus, liste de
  suggestions `surfaceContainer` (favori = étoile « Favori · ouvrir », recherche récente = horloge), clavier
  système en bas.
- **Curseur**, page « Motion · curseur » : `6-6368` (états), `6-6503` (prototype) ; règles de motion en annotations sur le
  composant `6-6358` (ancienne note `6-6521` dans Explorations) : soft burst 24 dp `primary`,
  contour 3 dp `onPrimary`, halo `primary` 28 % ; survol cliquable → cercle 30 dp `tertiary` ; appui →
  contraction 0.8 + onde ; survol texte → pilule 8 × 28 ; bord → flèche + lueur ; inactif → fondu.
