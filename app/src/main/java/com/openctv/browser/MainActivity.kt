package com.openctv.browser

import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.ReportDrawnAfter
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.openctv.browser.core.designsystem.OpenCtvTheme
import com.openctv.browser.core.designsystem.StartupScreen
import com.openctv.browser.core.remote.FocusRescue
import com.openctv.browser.core.remote.LocalFocusRescue
import com.openctv.browser.core.navigation.Destination
import com.openctv.browser.core.navigation.DestinationHost
import com.openctv.browser.core.navigation.PageStores
import com.openctv.browser.core.navigation.ScopedViewModels
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.navmode.NavigationModeContract
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.webview.HttpAuthMemory
import com.openctv.browser.core.webview.LockedWebViewFactory
import com.openctv.browser.core.webview.WebDataContract
import com.openctv.browser.core.zoom.PageZoomContract
import com.openctv.browser.features.adblock.domain.AdBlockContract
import com.openctv.browser.features.bookmarks.domain.BookmarksContract
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.ui.BrowserMenu
import com.openctv.browser.features.browser.ui.BrowserMenuViewModel
import com.openctv.browser.features.browser.ui.BrowserScreen
import com.openctv.browser.features.browser.ui.BrowserViewModel
import com.openctv.browser.features.browser.ui.PageKeyHandler
import com.openctv.browser.features.cursor.ui.CursorOverlay
import com.openctv.browser.features.cursor.ui.rememberCursorSession
import com.openctv.browser.features.history.domain.HistoryContract
import com.openctv.browser.features.history.ui.HistoryScreen
import com.openctv.browser.features.history.ui.HistoryViewModel
import com.openctv.browser.features.home.ui.HomeScreen
import com.openctv.browser.features.home.ui.HomeViewModel
import com.openctv.browser.features.search.domain.RecentSearchesContract
import com.openctv.browser.features.search.domain.SearchRequest
import com.openctv.browser.features.search.ui.SearchScreen
import com.openctv.browser.features.search.ui.SearchViewModel
import com.openctv.browser.features.settings.domain.ClearBrowsingData
import com.openctv.browser.features.settings.domain.SettingsContract
import com.openctv.browser.features.settings.ui.FilterListsStatus
import com.openctv.browser.features.settings.ui.SettingsScreen
import com.openctv.browser.features.settings.ui.SettingsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Racine de composition : seul endroit qui résout les dépendances (Koin) et construit les ViewModels.
 * Les écrans reçoivent leur ViewModel et ne connaissent pas Koin.
 */
class MainActivity : ComponentActivity() {
    private val bookmarks: BookmarksContract by inject()
    private val settings: SettingsContract by inject()
    private val adBlock: AdBlockContract by inject()
    private val webViewFactory: LockedWebViewFactory by inject()
    private val recentSearches: RecentSearchesContract by inject()
    private val securityExceptions: SecurityExceptionsContract by inject()
    private val httpAuthMemory: HttpAuthMemory by inject()
    private val pageZoom: PageZoomContract by inject()
    private val navigationModes: NavigationModeContract by inject()
    private val history: HistoryContract by inject()
    private val pageVisits: PageVisitsContract by inject()
    private val webData: WebDataContract by inject()
    private val pageStores: PageStores by inject()

    /** Effacement des données de navigation : une seule règle pour les Réglages et les deux écrans Historique. */
    private val clearBrowsingData by lazy { ClearBrowsingData(history, recentSearches, settings, webData) }

    /** Filet de sécurité du focus : l'écran affiché s'y inscrit, l'Activity lui confie les touches que personne n'a prises. */
    private val focusRescue = FocusRescue()

    /**
     * Une touche de la télécommande que la hiérarchie de vues n'a prise ([FocusRescue]) : aucun élément n'a le focus,
     * le navigateur le rend à sa page et la touche est rejouée (OK / Entrée avalés) ; Recherche n'ouvre jamais l'assistant
     * du système.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (super.dispatchKeyEvent(event)) return true
        val isKeyDown = event.action == KeyEvent.ACTION_DOWN
        return focusRescue.onUnhandledKey(event.keyCode, isKeyDown) { window.superDispatchKeyEvent(event) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Fenêtre de démarrage OpenCTV (thème Theme.OpenCTV.Starting) ; avant super.onCreate, elle bascule sur le thème normal.
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // Jamais l'économiseur d'écran de la TV sur OpenCTV : lire une page ou un menu se fait sans toucher la télécommande.
        // Porté par la fenêtre, donc tous les écrans, et rendu au système dès que l'app n'est plus affichée.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Charge le moteur WebView en tâche de fond pendant l'écran de démarrage (sans effet s'il ne le gère pas).
        webViewFactory.warmUp(this)
        // Listes de filtres périmées téléchargées au premier plan seulement, à chaque retour dans l'application.
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { adBlock.refreshIfStale() } }
        setContent {
            CompositionLocalProvider(LocalFocusRescue provides focusRescue) { OpenCtvTheme {
                // Destination hissée ici : l'accueil ouvre un site, le navigateur revient à l'accueil.
                // `null` le temps de lire la page de démarrage ; restaurée telle quelle après une recréation de
                // l'activité ou la mort du processus (la page de démarrage n'est jamais réappliquée).
                var destination: Destination? by rememberSaveable(stateSaver = Destination.NullableSaver) {
                    mutableStateOf(null)
                }
                LaunchedEffect(Unit) {
                    if (destination == null) destination = settings.launchUrl()?.let(Destination::Browser) ?: Destination.Home
                }
                // Déjà vrai après une recréation de l'activité : pas d'écran de démarrage le temps d'une image.
                val arePageStoresRead by produceState(initialValue = pageStores.areRead) {
                    pageStores.awaitRead()
                    value = true
                }
                // Filtres en cache prêts avant la première page, de démarrage ou restaurée après la mort du processus (attente
                // bornée). Même valeur de départ, pour la même raison.
                val areFiltersReady by produceState(initialValue = adBlock.areCachedListsLoaded) {
                    settings.settings.first { it !is Resource.Loading }
                    if (settings.current.isAdBlockEnabled) adBlock.awaitCachedLists()
                    value = true
                }
                val filterListsState by adBlock.filterLists.collectAsStateWithLifecycle()
                val filterListsStatus = FilterListsStatus(
                    lastUpdated = filterListsState.lastUpdated,
                    isUpdating = filterListsState.isUpdating,
                    hasFailed = filterListsState.error != null,
                )
                // L'accueil est la racine de la navigation : son ViewModel vit avec l'activité (et non
                // avec la destination) pour rendre le focus à l'élément quitté quand on y revient.
                val home = viewModel { HomeViewModel(bookmarks, settings) }
                // Écran OpenCTV tout de suite : la page de démarrage est lue (et la WebView prête) pendant ce temps.
                // Seule une page attend ses stockages et les filtres : l'accueil, les Réglages et l'Historique s'affichent sans eux.
                val isPageReady = arePageStoresRead && areFiltersReady
                val resolved = destination?.takeIf { it.isReady(isPageReady) } ?: run {
                    StartupScreen()
                    return@OpenCtvTheme
                }
                // Autres ViewModels : créés dans la portée de la destination (cf. DestinationHost).
                DestinationHost(resolved) { current ->
                    when (current) {
                        Destination.Home -> {
                            // Accueil utilisable : fin du démarrage pour les outils de mesure d'Android (« Fully drawn »).
                            ReportDrawnAfter { home.favorites.first { it !is Resource.Loading } }
                            HomeScreen(
                                viewModel = home,
                                onNavigate = { destination = it },
                                onExit = {
                                    // Ici aussi, pas seulement dans onDestroy : relancée aussitôt, l'app démarre avant lui.
                                    securityExceptions.clearSession()
                                    finish()
                                    // En dernier : le processus s'arrête ici si un mot de passe HTTP a été donné.
                                    httpAuthMemory.forgetOnExit()
                                },
                                searchInput = { request ->
                                    SearchInput(request, onOpen = home::onAddressChosen, onClose = home::onSearchClosed)
                                },
                            )
                        }
                        Destination.Settings -> SettingsScreen(
                            viewModel = viewModel {
                                SettingsViewModel(
                                    settings, bookmarks, securityExceptions, pageZoom,
                                    clearBrowsingData = clearBrowsingData,
                                )
                            },
                            filterLists = filterListsStatus,
                            // lifecycleScope : la mise à jour continue si l'utilisateur quitte les Réglages.
                            onRefreshFilterLists = { lifecycleScope.launch { adBlock.refreshNow() } },
                            onClose = { destination = Destination.Home },
                        )
                        is Destination.History -> HistoryScreen(
                            viewModel = viewModel {
                                HistoryViewModel(history, clearBrowsingData::clearHistory, focusedEntryId = current.focusedEntryId)
                            },
                            // Retour depuis la page ouverte ramène ici, sur cette entrée (cf. Destination.Browser.returnTo).
                            onOpen = { entry -> destination = Destination.Browser(entry.url, openedFromHistoryEntry = entry.id) },
                            onClose = { destination = Destination.Home },
                        )
                        is Destination.Browser -> {
                            // Les ViewModels survivent à une recréation de l'activité : leurs lambdas ne capturent que ces
                            // contrats, jamais une propriété de l'activité, qui la garderait en mémoire avec toutes ses vues.
                            val settings = settings
                            val clearBrowsingData = clearBrowsingData
                            // Page à rouvrir si Android tue l'app : celle qu'on regarde, pas celle d'arrivée. Tenue à part de
                            // `destination`, clé de cette portée : la changer recréerait le ViewModel à chaque navigation.
                            var urlToReopen by rememberSaveable { mutableStateOf(current.url) }
                            val browser = viewModel {
                                BrowserViewModel(
                                    urlToReopen,
                                    bookmarks,
                                    onPageVisited = settings::recordLastPage,
                                    hudHideDelay = { settings.current.hudHideDelay.delay },
                                    securityExceptions = securityExceptions,
                                    siteZooms = pageZoom,
                                    defaultZoom = settings.pageZoom,
                                    pageVisits = pageVisits,
                                    navigationModes = navigationModes,
                                )
                            }
                            LaunchedEffect(browser) {
                                browser.pageUrl.collect { urlToReopen = Destination.urlToReopen(savedUrl = urlToReopen, shownUrl = it) }
                            }
                            // Démarrage sur une page : terminé à son premier rendu (ou à l'erreur, l'avertissement affichés).
                            ReportDrawnAfter { browser.pageState.first { it !is PageState.Loading || it.isPageShown } }
                            // Curseur virtuel : la racine relie les features (le navigateur n'importe pas le curseur).
                            val cursor = rememberCursorSession(speedFactor = { settings.current.cursorSpeed.factor })
                            BrowserScreen(
                                pageKeys = PageKeyHandler { event -> cursor.onKeyEvent(event) },
                                cursor = { webView, isActive, isVisible ->
                                    CursorOverlay(
                                        session = cursor,
                                        webView = webView,
                                        isActive = isActive,
                                        isVisible = isVisible,
                                        onEnterInterface = browser::enterInterfaceMode,
                                    )
                                },
                                webViewFactory = webViewFactory,
                                viewModel = browser,
                                onClose = { destination = current.returnTo },
                                onHome = { destination = Destination.Home },
                                menu = {
                                    val menu = viewModel {
                                        BrowserMenuViewModel(
                                            pageUrl = browser.pageUrl,
                                            settings = settings,
                                            adBlock = adBlock,
                                            bookmarks = bookmarks,
                                            onAdBlockToggled = browser::onAdBlockToggled,
                                            onBookmarkToggled = browser::toggleBookmark,
                                            pageZoom = browser.pageZoom,
                                            onZoomChosen = browser::selectPageZoom,
                                            navigationMode = browser.navigationMode,
                                            onNavigationToggled = browser::toggleNavigationMode,
                                        )
                                    }
                                    BrowserMenu(
                                        viewModel = menu,
                                        onHome = browser::goHome,
                                        onHistory = browser::openHistory,
                                        onClose = browser::closeMenu,
                                    )
                                },
                                // Historique en surcouche : la page reste vivante dessous ; ViewModel neuf à chaque ouverture.
                                history = {
                                    ScopedViewModels("history") {
                                        HistoryScreen(
                                            viewModel = viewModel {
                                                HistoryViewModel(
                                                    history,
                                                    clearHistory = {
                                                        browser.forgetOpenPage()
                                                        clearBrowsingData.clearHistory()
                                                    },
                                                )
                                            },
                                            onOpen = { entry -> browser.onHistoryEntryChosen(entry.url) },
                                            onClose = browser::closeHistory,
                                        )
                                    }
                                },
                                addressInput = { request ->
                                    SearchInput(
                                        request,
                                        onOpen = browser::onAddressChosen,
                                        onClose = browser::closeAddressInput,
                                    )
                                },
                            )
                        }
                    }
                }
            } }
        }
    }

    override fun onDestroy() {
        // L'app est fermée (récents compris), pas seulement recréée : fin des exceptions de sécurité « jusqu'à la fermeture » et
        // des mots de passe HTTP.
        if (isFinishing) securityExceptions.clearSession()
        super.onDestroy()
        if (isFinishing) httpAuthMemory.forgetOnExit()
    }

    /** Saisie d'adresse / recherche en surcouche de l'écran qui l'ouvre, avec un ViewModel neuf à chaque ouverture. */
    @Composable
    private fun SearchInput(request: SearchRequest, onOpen: (String) -> Unit, onClose: () -> Unit) {
        ScopedViewModels(request) {
            SearchScreen(
                viewModel = viewModel { SearchViewModel(request, bookmarks, recentSearches, settings) },
                onOpen = onOpen,
                onClose = onClose,
            )
        }
    }
}
