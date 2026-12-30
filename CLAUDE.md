# CLAUDE.md

Reach : navigateur web pour Android TV / Google TV, basé sur Android System WebView, pilotable entièrement à
la télécommande, sans pub ni télémétrie. App Kotlin / Compose for TV (`applicationId` `com.reach.browser`). Le produit
s'appelle Reach ; le dépôt, le `namespace` et le code gardent le nom `openctv`.

Le code fait foi sur ce fichier.

## À lire selon la tâche

- **Avant toute tâche : `.claude/docs/product.md`**, le brief produit : ce qu'on construit, pour qui, et les
  enjeux (D-pad, UI à 10 pieds, vie privée, sécurité WebView, performance TV).
- Avant de coder : `.claude/docs/architecture.md` (feature folders, surcouches, découpage) et
  `.claude/docs/conventions.md` (pièges du focus, WebView, touches de la télécommande, tests).
- Écran ou composant : `.claude/docs/design.md`. Il fait foi pour les valeurs de la maquette Figma.
- Worktrees, plan et cycle de vie d'une tâche : `.claude/docs/workflows.md`.
- Installation sur la TV, signature, Baseline Profile : `.claude/docs/release.md`.

## Commandes

- Tests : `./gradlew :app:testDebugUnitTest` (`--tests "<classe>"` pour une seule classe).
- **Claude ne lance pas de build applicatif ni d'installation** : c'est à l'utilisateur, sur sa TV
  (`192.168.1.112:5555`). Seul l'agent `qa`, lancé sur demande explicite, installe et pilote l'app. Les agents
  exécutent en revanche les tests unitaires.

## Règles du projet

- **Le focus ne se perd jamais** : chaque écran a un élément focalisé visible, et Retour a un comportement
  prévisible. Un écran où une flèche ne fait rien est un bug bloquant.
- **Vie privée** : aucun SDK d'analytics, de crash reporting tiers ou de publicité. Rien ne quitte la TV hormis la
  navigation de l'utilisateur et le téléchargement des listes de filtres.
- **WebView verrouillée par défaut** : pas d'accès fichier, pas de `addJavascriptInterface`, erreurs SSL annulées
  (`proceed()` seulement pour une exception explicite hôte + empreinte de certificat choisie par l'utilisateur,
  page principale seulement), pages HTTP jamais affichées sans avertissement. Détail : `product.md`, enjeu 4.
- Nouveau repository : pattern contract (`*Contract` + `*Impl`, câblés dans Koin). État en `Resource<T>` exposé
  par `StateFlow`, collecté avec `collectAsStateWithLifecycle()` ; pas de logique métier dans les composables.
- Compose for TV pour tout composant focalisable.
- Tests JUnit en Given / When / Then, orientés comportement utilisateur.
- Dépendances : versions dans `gradle/libs.versions.toml`, publiées depuis au moins 10 jours.
- Impact minimal, pas de correctif temporaire.

## Boucle agentique

Une tâche = une issue GitHub = un worktree = une branche. `/dev` ouvre `.claude/worktrees/<réf>` depuis
`origin/main` (`.claude/scripts/worktree.sh setup <réf> <branche>`) et y fait travailler `dev-integration`
(sonnet) puis `dev-architecture` (opus) jusqu'à la PR ; `qa` (opus) valide sur la TV au D-pad, sur demande
explicite seulement car coûteux en tokens. `/dev-with-plan` fait d'abord valider un plan écrit dans `tasks/` ;
`/issue` découpe un besoin en issues, créées après validation. Aucun agent ne supprime de worktree : le
nettoyage passe par `/worktree-clean`, une fois la PR fusionnée.

Le skill `.claude/skills/improve-codebase-architecture/` est une dépendance importée de
`dev-architecture` : il reste identique à sa version de référence, ne le modifie pas.
