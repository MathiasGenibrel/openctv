# Installation sur la TV, release et Baseline Profile

> À lire avant de donner à l'utilisateur une commande d'installation, de toucher à la signature ou de régénérer
> le Baseline Profile. Ces commandes sont lancées par l'utilisateur, pas par un agent.

Appareil : TCL Smart TV Pro (G08), Android 14 / API 34, ADB réseau `192.168.1.112:5555`. L'adresse dépend du réseau : si
la TV ne répond pas, la relire dans ses réglages, et vérifier son nom avant d'installer
(`adb shell settings get global device_name`).

## Installer

```bash
adb connect 192.168.1.112:5555 && ANDROID_SERIAL=192.168.1.112:5555 ./gradlew :app:installDebug
adb connect 192.168.1.112:5555 && ANDROID_SERIAL=192.168.1.112:5555 ./gradlew :app:installRelease
```

Deux applis côte à côte, chacune avec ses données : debug `com.reach.browser.dev` (« Reach Dev ») et release
`com.reach.browser` (« Reach »). L'une n'écrase jamais l'autre. L'activité est la classe
`com.openctv.browser.MainActivity` dans les deux cas : elle se lance par
`com.reach.browser/com.openctv.browser.MainActivity` (`com.reach.browser.dev/com.openctv.browser.MainActivity` en debug).

**Pourquoi deux noms** : l'`applicationId` (`com.reach.browser`) est l'identifiant de l'app pour Android ; le
`namespace` et les packages Kotlin (`com.openctv.browser`) désignent le code, qui garde le nom du dépôt. Seul le premier a
changé avec le nom Reach. De même, les propriétés de signature restent `openctv.release.*` et la base `openctv.db`.

Pour Android, Reach est donc une autre app qu'OpenCTV (`com.openctv.browser`) : les données d'une installation OpenCTV se
copient à la main d'un paquet à l'autre, hors de l'app, puis OpenCTV se désinstalle. C'est pour cela que les noms de la
base et des fichiers DataStore ne doivent pas changer.

`installRelease` : R8, ressources réduites et Baseline Profile (`app/src/release/generated/baselineProfiles/`).

## Signature

Par défaut, la release est signée par la clé debug locale : le build s'installe sur la TV mais n'est **pas
distribuable** (clé debug publique, propre à chaque machine).

Vraie clé, jamais commitée : `OPENCTV_RELEASE_STORE_FILE` / `_STORE_PASSWORD` / `_KEY_ALIAS` / `_KEY_PASSWORD`
(environnement), ou `openctv.release.store_file` / `.store_password` / `.key_alias` / `.key_password` dans
`local.properties`. Le chemin du keystore est absolu, ou relatif à `app/`.

## Régénérer le Baseline Profile

Après un changement important de parcours, TV branchée en ADB (environ 10 min, rejoue le parcours à la
télécommande) :

```bash
ANDROID_SERIAL=192.168.1.112:5555 ./gradlew :baselineprofile:connectedNonMinifiedReleaseAndroidTest
```

- L'app profilée a son propre identifiant (`com.reach.browser.profile`) : Reach, ses favoris et ses réglages ne sont
  pas touchés, rien à réinstaller.
- Sur la TCL, Gradle signale « There were failing tests » alors que les 2 tests passent (`startup` et
  `journey`, 0 échec dans le rapport) : les sorties sont bien produites. La suite se fait avec
  `./gradlew :app:generateReleaseBaselineProfile -x :baselineprofile:connectedNonMinifiedReleaseAndroidTest`,
  puis commiter `app/src/release/generated/baselineProfiles/`.
- Le plugin rend lui-même profilables (`<profileable shell>`) les seuls variants `nonMinifiedRelease` et
  `benchmarkRelease` : la release installée n'est pas profilable.
