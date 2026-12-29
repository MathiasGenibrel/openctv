package com.openctv.browser.features.browser.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.navmode.NavigationMode
import com.openctv.browser.core.navmode.NavigationModeContract
import com.openctv.browser.core.navmode.navigationModeOf
import com.openctv.browser.core.remote.RemoteAction
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SiteHost
import com.openctv.browser.core.webview.HttpAuthRequest
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.MediaCommand
import com.openctv.browser.core.webview.NavigationDecision
import com.openctv.browser.core.webview.ProtectedMediaRequest
import com.openctv.browser.core.webview.RefusedContent
import com.openctv.browser.core.webview.ScrollDirection
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.core.webview.WebNavigationPolicy
import com.openctv.browser.core.webview.WebPageListener
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.core.zoom.PageZoomContract
import com.openctv.browser.core.zoom.effectiveZoom
import com.openctv.browser.features.bookmarks.domain.BookmarkUrl
import com.openctv.browser.features.bookmarks.domain.BookmarksContract
import com.openctv.browser.features.browser.domain.BackAction
import com.openctv.browser.features.browser.domain.BrowserHud
import com.openctv.browser.features.browser.domain.BrowserLayers
import com.openctv.browser.features.browser.domain.BrowserMode
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.ElementKeyAction
import com.openctv.browser.features.browser.domain.ElementKeys
import com.openctv.browser.features.browser.domain.KeyPhase
import com.openctv.browser.features.browser.domain.NavigationOrigin
import com.openctv.browser.features.browser.domain.PadKey
import com.openctv.browser.features.browser.domain.HudAutoHide
import com.openctv.browser.features.browser.domain.LastPageRecorder
import com.openctv.browser.features.browser.domain.PageQuestion
import com.openctv.browser.features.browser.domain.PageQuestions
import com.openctv.browser.features.browser.domain.PageRefresh
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.domain.PageTextFocus
import com.openctv.browser.features.browser.domain.PendingNavigation
import com.openctv.browser.features.browser.domain.isSameAddress
import com.openctv.browser.features.browser.domain.isVeiled
import com.openctv.browser.features.browser.domain.revealedByCommit
import com.openctv.browser.features.browser.domain.withProgress
import com.openctv.browser.features.browser.domain.PageUnderError
import com.openctv.browser.features.browser.domain.Relaunch
import com.openctv.browser.features.browser.domain.RemoteKey
import com.openctv.browser.features.browser.domain.RevealKeyGuard
import com.openctv.browser.features.browser.domain.ToolbarState
import com.openctv.browser.features.browser.domain.backAction
import com.openctv.browser.features.browser.domain.browserHudOf
import com.openctv.browser.features.browser.domain.siteLabelOf
import com.openctv.browser.features.browser.domain.toolbarStateOf
import com.openctv.browser.features.search.domain.SearchMode
import com.openctv.browser.features.search.domain.SearchRequest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Ordre adressé à la vue, qui l'exécute sur sa WebView (la vue exécute, le ViewModel décide). */
sealed interface BrowserCommand {
    /** L'ordre vise la page dans sa WebView : il est abandonné si elle meurt. Sinon il concerne l'écran et reste valable. */
    val targetsPage: Boolean get() = true

    data class Load(val url: String) : BrowserCommand
    data object GoBack : BrowserCommand
    data object GoForward : BrowserCommand
    data object Reload : BrowserCommand
    data object Stop : BrowserCommand

    /** Demander au lecteur de quitter le plein écran (la vue appelle `onCustomViewHidden`). */
    data object ExitFullscreen : BrowserCommand

    /** Retour depuis la première page : quitter le navigateur vers l'écran d'où l'on vient (accueil, Historique). */
    data object Close : BrowserCommand {
        override val targetsPage get() = false
    }

    /** « Accueil » (menu, écran d'erreur) : quitter le navigateur vers l'accueil, quel que soit l'écran d'origine. */
    data object GoHome : BrowserCommand {
        override val targetsPage get() = false
    }

    /** Chaîne + / − : défile la WebView d'un écran. */
    data class ScrollPage(val direction: ScrollDirection) : BrowserCommand

    /** Touche média : commande sur la vidéo de la page. */
    data class Media(val command: MediaCommand) : BrowserCommand
}

/** Aucun paramètre par défaut : un oubli de câblage dans la racine de composition ne compile pas. */
class BrowserViewModel(
    initialUrl: String,
    private val bookmarks: BookmarksContract,
    /** Page à mémoriser pour « Reprendre la dernière page », cf. [LastPageRecorder]. */
    onPageVisited: (String) -> Unit,
    /** Délai d'inactivité avant masquage de l'interface, lu à chaque activité (`null` = jamais). */
    hudHideDelay: () -> Duration?,
    /** Exceptions de sécurité accordées (HTTP, certificat) : décident d'avertir ou d'afficher la page. */
    private val securityExceptions: SecurityExceptionsContract,
    /** Sites avec leur propre zoom ; les autres suivent [defaultZoom]. */
    private val siteZooms: PageZoomContract,
    /** Zoom des Réglages pour les sites sans zoom propre. */
    private val defaultZoom: StateFlow<PageZoom>,
    /** Historique : reçoit chaque page principale réellement affichée (jamais un avertissement ni une erreur). */
    private val pageVisits: PageVisitsContract,
    /** Sites passés en navigation par éléments ; les autres sont au curseur. */
    private val navigationModes: NavigationModeContract,
) : ViewModel(), WebPageListener {
    private val _pageUrl = MutableStateFlow(initialUrl)

    /**
     * Adresse dont parle l'écran : la page visible, suivie aussi dans les applications monopage ([onUrlChanged]), ou celle
     * qui la recouvre (voile de chargement, erreur, avertissement). Un lien suivi n'y change rien tant que le moteur ne l'a
     * pas validé. Cadenas, favori, zoom et mode de navigation en découlent.
     */
    val pageUrl: StateFlow<String> = _pageUrl.asStateFlow()

    /**
     * Zoom de la page affichée : celui de son hôte exact, sinon celui des Réglages. Suit la page (redirection,
     * lien vers un autre site) ; la vue l'applique à sa WebView sans la recharger.
     */
    val pageZoom: StateFlow<PageZoom> = combine(_pageUrl, siteZooms.sites, defaultZoom) { url, sites, default ->
        effectiveZoom(url, (sites as? Resource.Success)?.data.orEmpty(), default)
    }.distinctUntilChanged().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        effectiveZoom(initialUrl, (siteZooms.sites.value as? Resource.Success)?.data.orEmpty(), defaultZoom.value),
    )

    /**
     * Mode de navigation de la page affichée : celui de son hôte exact, sinon le curseur. Suit la page (redirection,
     * lien vers un autre site), donc le mode mémorisé est réappliqué à chaque page principale de cet hôte.
     */
    val navigationMode: StateFlow<NavigationMode> = combine(_pageUrl, navigationModes.elementHosts) { url, hosts ->
        navigationModeOf(url, (hosts as? Resource.Success)?.data.orEmpty())
    }.distinctUntilChanged().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        navigationModeOf(initialUrl, (navigationModes.elementHosts.value as? Resource.Success)?.data.orEmpty()),
    )

    private val _canGoBack = MutableStateFlow(false)
    private val _canGoForward = MutableStateFlow(false)

    /**
     * Hôtes acceptés malgré un certificat invalide (exception accordée) : celui de la page affichée et, tant qu'elle
     * attend le serveur, celui de la page demandée. La barre ne signale que celui de [pageUrl].
     */
    private val _unverifiedCertificateHosts = MutableStateFlow<Set<String>>(emptySet())

    /** Dernier hôte pour lequel un message « page non sécurisée » a été montré : un seul message par site visité. */
    private var announcedInsecureHost: String? = null

    /** Dernière adresse entrée dans l'historique de la WebView ([onUrlChanged]) : la page qu'elle affiche vraiment. */
    private var committedUrl: String? = null

    /**
     * [committedUrl] n'a rien à montrer : entrée dans l'historique en échec (page d'erreur du moteur), ou simple étape vers une
     * page protégée que l'utilisateur n'a pas ouverte ([leaveProtectedPage]).
     */
    private var isCommittedPageEmpty = false

    /** Page où mène Retour depuis la page en échec ([isCommittedPageEmpty]), pour la nommer ; `null` = inconnue. */
    private var urlBehindFailure: String? = null

    /** Page que la WebView affiche vraiment et qu'on peut rendre à l'utilisateur sans la recharger ; `null` = aucune. */
    private val intactPageUrl: String? get() = committedUrl.takeUnless { isCommittedPageEmpty }

    /** Navigation demandée, pas encore validée par le moteur ; `null` = aucune. Affichée si [_pageState] est `Loading`. */
    private var pendingNavigation: PendingNavigation? = null

    /** L'écran d'erreur affiché remplace une navigation que le moteur a abandonnée sans dire pourquoi ([onContentRefused]). */
    private var isAbandonedWithoutPage = false
    private var announceJob: Job? = null

    private val lastPage = LastPageRecorder(viewModelScope, onPageVisited)

    /** Titre de la page en cours de chargement ou affichée ; vide tant que la page n'en a pas donné. */
    private var pageTitle: String = ""

    /** Page affichée déjà enregistrée dans l'historique : un titre tardif la complète. `null` = rien d'enregistré. */
    private var recordedUrl: String? = null

    /** L'historique a été effacé pendant que cette page est ouverte ([forgetOpenPage]) : elle n'y revient pas d'elle-même. */
    private var isPageForgotten = false

    /** Adresse de la page en échec affichée par l'écran d'erreur (significative en [PageState.Error] seulement). */
    private var failedUrl: String = initialUrl

    private val _webViewGeneration = MutableStateFlow(0)

    /** Change quand la WebView doit être remplacée ([onRendererGone]) : la vue en crée une neuve, puis [onWebViewReady]. */
    val webViewGeneration: StateFlow<Int> = _webViewGeneration.asStateFlow()

    /** La WebView est morte et sa remplaçante n'est pas encore là : aucun ordre ne lui est envoyé. */
    private var isWebViewLost = false

    /**
     * Page que recouvrait un écran d'erreur ou d'avertissement quand sa WebView a été remplacée (moteur mort, activité
     * recréée). La neuve ne la contient pas : Retour depuis l'avertissement la recharge, au lieu de la ré-afficher.
     */
    private var lostPageUrl: String? = null

    /** L'app est en pause ou en arrière-plan, ou vient d'en revenir : une mort du moteur annoncée maintenant date de là. */
    private var mayHaveDiedOffScreen = false
    private var offScreenLossJob: Job? = null

    private val pageTextFocus = PageTextFocus()

    private val _pageState = MutableStateFlow(freshStateFor(initialUrl))
    val pageState: StateFlow<PageState> = _pageState.asStateFlow()

    private val _commands = Channel<BrowserCommand>(Channel.BUFFERED)
    val commands: Flow<BrowserCommand> = _commands.receiveAsFlow()

    private val _layers = MutableStateFlow(BrowserLayers())

    /**
     * Couches au-dessus de la page (saisie, menu, mode interface) : qui reçoit le D-pad et Retour. La page,
     * sa WebView et son historique restent vivants dessous : fermer une couche ne recharge rien.
     */
    val layers: StateFlow<BrowserLayers> = _layers.asStateFlow()

    /** Vidéo protégée, mot de passe HTTP : ce que la page demande à l'utilisateur ([BrowserLayers.pageQuestion]). */
    private val pageQuestions = PageQuestions(securityExceptions) { question ->
        _layers.update { it.copy(pageQuestion = question) }
        leaveVideoForQuestion()
    }

    private val _isCursorHelpRequested = MutableStateFlow(true)
    private var cursorHelpJob: Job? = null

    private val _notice = MutableStateFlow<BrowserNotice?>(null)
    private var noticeJob: Job? = null

    /** Message bref (échec d'un favori…), effacé seul après [NOTICE_DURATION]. `null` = aucun. */
    val notice: StateFlow<BrowserNotice?> = _notice.asStateFlow()

    private val autoHide = HudAutoHide(viewModelScope, hudHideDelay)
    private val revealKeys = RevealKeyGuard()
    private val elementKeys = ElementKeys()

    /** Barre d'outils, aide et pointeur affichés par-dessus la page (masqués à l'inactivité, cf. [HudAutoHide]). */
    val hud: StateFlow<BrowserHud> = combine(
        combine(_layers, _pageState, _isCursorHelpRequested, autoHide.isIdle, _notice, ::HudInputs),
        navigationMode,
    ) { inputs, mode ->
        browserHudOf(
            inputs.layers, inputs.pageState, inputs.isCursorHelpRequested, inputs.isIdle,
            isNoticeShown = inputs.notice != null, navigationMode = mode,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        currentHud(),
    )

    init {
        showCursorHelp()
        // Un changement de couche, d'état de la page (menu fermé, chargement fini…) ou de message bref (affiché,
        // effacé) compte comme une activité : l'interface ne se masque jamais juste après, le délai repart de zéro.
        viewModelScope.launch {
            val pageStateKind = _pageState.map { it::class to it.isVeiled }.distinctUntilChanged()
            val isNoticeShown = _notice.map { it != null }.distinctUntilChanged()
            combine(_layers, pageStateKind, isNoticeShown) { _, _, _ -> }.collect { autoHide.onUserActivity() }
        }
    }

    private fun currentHud() = browserHudOf(
        _layers.value, _pageState.value, _isCursorHelpRequested.value, autoHide.isIdle.value,
        isNoticeShown = _notice.value != null, navigationMode = navigationMode.value,
    )

    private class HudInputs(
        val layers: BrowserLayers,
        val pageState: PageState,
        val isCursorHelpRequested: Boolean,
        val isIdle: Boolean,
        val notice: BrowserNotice?,
    )

    /**
     * Une touche de la télécommande vient d'arriver (appui, répétition ou relâchement) : elle relance le minuteur.
     * Renvoie `true` si elle ne doit rien faire d'autre que réafficher l'interface masquée : la touche qui
     * réaffiche est avalée jusqu'à son relâchement ([RevealKeyGuard]), rien n'est transmis à la page, au curseur
     * ni à la barre. Retour garde son rôle et réaffiche aussi, comme toute touche en navigation par éléments
     * ([BrowserHud.isRevealKeySwallowed]).
     */
    fun onRemoteKey(key: RemoteKey): Boolean {
        val isSwallowable = currentHud().isRevealKeySwallowed
        autoHide.onUserActivity()
        return revealKeys.swallows(key, isHudHidden = isSwallowable)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val isBookmarked: StateFlow<Boolean> = _pageUrl
        .flatMapLatest { bookmarks.isBookmarked(it) }
        .map { resource -> resource is Resource.Success && resource.data }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    /** Contenu de la barre d'outils (boutons actifs, Actualiser/Arrêter, adresse, favori). */
    val toolbar: StateFlow<ToolbarState> = combine(
        combine(_pageState, _pageUrl, _unverifiedCertificateHosts, ::Triple),
        combine(_canGoBack, _canGoForward, isBookmarked, ::Triple),
    ) { (pageState, pageUrl, unverifiedHosts), (canGoBack, canGoForward, isBookmarked) ->
        val unverifiedHost = SiteHost.of(pageUrl).takeIf { it in unverifiedHosts }
        toolbarStateOf(pageState, pageUrl, canGoBack, canGoForward, isBookmarked, unverifiedHost)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        toolbarStateOf(_pageState.value, initialUrl, false, false, false),
    )

    /**
     * Une WebView vierge vient d'être créée (ouverture de l'écran, ou recréation de l'activité alors
     * que ce ViewModel survit) : elle charge la page courante. Sauf si l'écran affiché attend un geste de
     * l'utilisateur : page arrêtée (elle ne revient que sur Réessayer, sinon une page trop lourde tournerait en
     * boucle), ou erreur / avertissement sous lequel la WebView a été remplacée ([onRendererGone]).
     */
    fun onWebViewReady() {
        val isReplacement = isWebViewLost
        isWebViewLost = false
        forgetHistory()
        val error = _pageState.value as? PageState.Error
        val isAwaitingUser = error != null && (isReplacement || error.cause == LoadErrorCause.RendererGone)
        if (!isAwaitingUser) load(_pageUrl.value)
    }

    /** Page, historique et navigation en attente vivent dans la WebView : une WebView neuve n'en a pas. */
    private fun forgetHistory() {
        pageQuestions.closeAll()
        if (!isPageDisplayed) lostPageUrl = intactPageUrl ?: lostPageUrl
        committedUrl = null
        isCommittedPageEmpty = false
        urlBehindFailure = null
        pendingNavigation = null
        _canGoBack.value = false
        _canGoForward.value = false
    }

    /** L'app passe en pause (Accueil, panneau du système par-dessus) : Android peut dès lors reprendre la RAM de la page. */
    fun onScreenHidden() {
        lastPage.flush()
        offScreenLossJob?.cancel()
        mayHaveDiedOffScreen = true
    }

    /**
     * L'app a repris la main. Une app gelée en arrière-plan n'apprend la mort du moteur qu'à son réveil, juste après ce
     * moment : elle compte encore comme hors écran pendant [OFF_SCREEN_LOSS_GRACE].
     */
    fun onScreenShown() {
        offScreenLossJob?.cancel()
        offScreenLossJob = viewModelScope.launch {
            delay(OFF_SCREEN_LOSS_GRACE)
            mayHaveDiedOffScreen = false
        }
    }

    /**
     * Le moteur de rendu est mort : la WebView est remplacée. Ce que voit l'utilisateur dépend de ce qu'il regardait :
     * - un écran d'erreur ou d'avertissement : il reste, avec son Retour ([lostPageUrl]) ;
     * - autre chose que l'app (RAM reprise en pause ou en arrière-plan) : la page se recharge d'elle-même, une seule fois ;
     * - la page : écran d'erreur, et elle ne revient que sur Réessayer.
     */
    override fun onRendererGone() {
        val isErrorShown = !isPageDisplayed
        val isOffScreenLoss = mayHaveDiedOffScreen
        mayHaveDiedOffScreen = false
        isWebViewLost = true
        dropPageCommands()
        forgetHistory()
        when {
            isErrorShown -> Unit
            isOffScreenLoss -> load(_pageUrl.value)
            else -> onLoadError(WebLoadError(_pageUrl.value, LoadErrorCause.RendererGone))
        }
        _webViewGeneration.update { it + 1 }
    }

    /** Les ordres en attente visaient la page morte : la WebView neuve ne doit pas les recevoir. */
    private fun dropPageCommands() {
        val pending = generateSequence { _commands.tryReceive().getOrNull() }.toList()
        pending.filterNot { it.targetsPage }.forEach { _commands.trySend(it) }
    }

    fun retry() = load(_pageUrl.value)

    /**
     * Retour retire la couche la plus haute, ré-affiche la page restée sous un écran d'erreur, annule la navigation en
     * attente, recule dans l'historique, puis revient à l'accueil : la règle est dans [backAction], le ViewModel n'en
     * fournit que les faits.
     */
    fun onBack(canGoBack: Boolean) {
        autoHide.onUserActivity()
        val shownPageUrl = intactPageUrl ?: lostPageUrl
        when (_layers.value.backAction(canGoBack, pageUnderError(shownPageUrl), isNavigationCancelable)) {
            BackAction.DismissError -> shownPageUrl?.let(::showPreviousPage)
            BackAction.CancelLoading -> cancelNavigation()
            BackAction.ExitFullscreen -> _commands.trySend(BrowserCommand.ExitFullscreen)
            BackAction.CloseHistory -> closeHistory()
            BackAction.CloseAddressInput -> closeAddressInput()
            BackAction.CloseMenu -> closeMenu()
            BackAction.RefusePageQuestion -> refusePageQuestion()
            BackAction.ExitInterface -> exitInterfaceMode()
            BackAction.CollapseWarningOptions -> setWarningOptionsOpen(false)
            BackAction.GoBackInHistory -> goBackInHistory()
            BackAction.LeaveBrowser -> _commands.trySend(BrowserCommand.Close)
        }
    }

    /**
     * Ce que l'écran d'erreur recouvre : la dernière page entrée dans l'historique ([shownPageUrl]) n'est pas celle
     * en échec (ex. certificat refusé, schéma interdit), la WebView l'affiche donc toujours dessous ([backAction]).
     */
    private fun pageUnderError(shownPageUrl: String?): PageUnderError {
        val error = _pageState.value as? PageState.Error ?: return PageUnderError.None
        val isPreviousPageBehind = shownPageUrl != null && shownPageUrl != failedUrl
        return when {
            !isPreviousPageBehind -> PageUnderError.None
            error.warning != null -> PageUnderError.BehindSecurityWarning
            else -> PageUnderError.BehindLoadError
        }
    }

    /**
     * L'écran d'erreur se retire : la page que la WebView n'a jamais quittée redevient visible, sans rechargement.
     * Si son moteur est mort entre-temps ([lostPageUrl]), elle est rechargée.
     */
    private fun showPreviousPage(url: String) {
        val isPageLost = committedUrl == null
        if (isPageLost) return load(url)
        setWarningOptionsOpen(false)
        _pageUrl.value = url
        _pageState.value = PageState.Loaded(siteLabelOf(url))
    }

    /**
     * Une navigation attend le serveur au-dessus d'une page intacte : Retour l'annule. Sauf si elle vient elle-même d'un
     * Retour : l'utilisateur qui insiste veut reculer encore, pas revenir sur la page qu'il quitte.
     */
    private val isNavigationCancelable: Boolean
        get() {
            val state = _pageState.value as? PageState.Loading ?: return false
            val pending = pendingNavigation ?: return false
            val isPageBehind = state.isPageShown || intactPageUrl != null
            return isPageBehind && !pending.isGoingBack
        }

    /** Arrêter ou Retour pendant une navigation en attente. */
    private fun cancelNavigation() {
        _commands.trySend(BrowserCommand.Stop)
        abandonNavigation()
    }

    /**
     * La navigation en attente n'aboutira pas : la page que la WebView n'a jamais quittée redevient la page courante, avec
     * son adresse. S'il n'y en a pas (première page, page en échec), un écran d'erreur remplace la WebView vide.
     */
    private fun abandonNavigation(cause: LoadErrorCause = LoadErrorCause.Unknown) {
        val isPageShown = (_pageState.value as? PageState.Loading)?.isPageShown == true
        val shownUrl = if (isPageShown) _pageUrl.value else intactPageUrl
        pendingNavigation = null
        pageQuestions.onNavigationAbandoned()
        if (shownUrl == null) {
            onLoadError(WebLoadError(_pageUrl.value, cause))
            isAbandonedWithoutPage = cause == LoadErrorCause.Unknown
            return
        }
        _pageUrl.value = shownUrl
        _pageState.value = PageState.Loaded(siteLabelOf(shownUrl))
    }

    private fun goBackInHistory() {
        awaitHistoryPage(isGoingBack = true)
        _commands.trySend(BrowserCommand.GoBack)
    }

    /** Précédent, Suivant ou Retour : cette attente remplace celle en cours, dont la fin n'aura plus rien à dire à l'écran. */
    private fun awaitHistoryPage(isGoingBack: Boolean) {
        // Page validée qui charge encore : c'est elle qui se termine ou est remplacée, il n'y a pas d'autre attente à suivre.
        val isNothingAwaited = pendingNavigation == null && _pageState.value !is PageState.Loaded
        if (isNothingAwaited) return
        pendingNavigation = PendingNavigation(isShownPageLoading = isShownPageLoading, isGoingBack = isGoingBack)
        if (_pageState.value.isVeiled) dropRequestedAddress(isGoingBack)
    }

    /**
     * L'adresse sous le voile n'est plus demandée : l'écran parle de la page que la WebView affiche encore ou, si elle est en
     * échec, de celle que Retour recharge, toujours sous le voile.
     */
    private fun dropRequestedAddress(isGoingBack: Boolean) {
        val shownUrl = intactPageUrl
        val url = shownUrl ?: urlBehindFailure.takeIf { isGoingBack } ?: return
        _pageUrl.value = url
        _pageState.value = PageState.Loading(siteLabelOf(url), progress = 0f, isPageShown = shownUrl != null)
    }

    /** « Options avancées » d'un avertissement de sécurité : déplie ou replie le panneau. */
    fun toggleWarningOptions() {
        val isWarningShown = (_pageState.value as? PageState.Error)?.warning != null
        if (isWarningShown) setWarningOptionsOpen(!_layers.value.isWarningOptionsOpen)
    }

    private fun setWarningOptionsOpen(isOpen: Boolean) {
        _layers.update { it.copy(isWarningOptionsOpen = isOpen) }
    }

    /** « Retour en sécurité » : quitte l'avertissement comme Retour (page précédente, sinon accueil). */
    fun returnToSafety(canGoBack: Boolean) {
        setWarningOptionsOpen(false)
        onBack(canGoBack)
    }

    /**
     * « Afficher la page » / « Continuer malgré tout » : accorde l'exception de l'avertissement affiché (hôte, et
     * empreinte du certificat pour un certificat) pour la session, ou sur la TV si [isRemembered], puis recharge la
     * page. Sans exception descriptible (hôte ou certificat illisible), rien n'est accordé.
     */
    fun continueDespiteWarning(isRemembered: Boolean) {
        val warning = (_pageState.value as? PageState.Error)?.warning ?: return
        val exception = warning.exception ?: return
        viewModelScope.launch {
            val result = securityExceptions.allow(exception, isRemembered)
            if (result is Resource.Error) {
                // Le message d'échec ne doit pas être remplacé par « page non sécurisée » : le site est déjà annoncé.
                announcedInsecureHost = exception.host
                showNotice(BrowserNotice.SecurityExceptionNotSaved)
            }
            load(warning.url)
        }
    }

    override fun onProtectedMediaRequested(request: ProtectedMediaRequest) {
        val isOtherPageAwaited = pendingNavigation != null && _pageState.value.isVeiled
        pageQuestions.askProtectedMedia(request, _pageUrl.value, isPageVisible = isPageDisplayed && !isOtherPageAwaited)
    }

    override fun onProtectedMediaWithdrawn(request: ProtectedMediaRequest) = pageQuestions.onWithdrawn(request)

    override fun onHttpAuthRequested(request: HttpAuthRequest) = pageQuestions.askSignIn(request, isPageVisible = isPageDisplayed)

    /** Vidéo protégée autorisée pour le site de [asked], jusqu'à la fermeture de l'app ou sur la TV si [isRemembered]. */
    fun allowProtectedMedia(asked: PageQuestion.ProtectedMedia, isRemembered: Boolean) {
        if (_layers.value.pageQuestion != asked) return
        viewModelScope.launch {
            val result = securityExceptions.allow(asked.site, isRemembered)
            if (result is Resource.Error) showNotice(BrowserNotice.SecurityExceptionNotSaved)
        }
        pageQuestions.grant(asked)
    }

    fun signIn(asked: PageQuestion.SignIn, user: String, password: String) = pageQuestions.signIn(asked, user, password)

    /** « Refuser », « Annuler » ou Retour. Sans son mot de passe, la page demandée laisse la place à celle d'avant. */
    fun refusePageQuestion() {
        when (val refused = pageQuestions.refuse()) {
            is PageQuestion.ProtectedMedia -> showNotice(BrowserNotice.ProtectedMediaRefused(refused.site.host))
            is PageQuestion.SignIn -> if (refused.isForPage) leaveProtectedPage()
            null -> Unit
        }
    }

    /**
     * Sans son mot de passe, la page demandée laisse la place à celle d'avant. Sauf si celle-ci y menait d'elle-même, sans clic :
     * la page d'accueil d'une box, qui ne fait que rediriger, est blanche. L'écran d'erreur la remplace, et Retour la saute.
     */
    private fun leaveProtectedPage() {
        val urlOpenedByPage = pendingNavigation?.takeIf { it.origin == NavigationOrigin.Page }?.url
        if (urlOpenedByPage == null) return abandonNavigation(LoadErrorCause.PasswordRequired)
        isCommittedPageEmpty = true
        onLoadError(WebLoadError(urlOpenedByPage, LoadErrorCause.PasswordRequired))
    }

    /** Une question ne se voit pas sous une vidéo plein écran, que la vidéo ou la question arrive en premier. */
    private fun leaveVideoForQuestion() {
        val layers = _layers.value
        if (layers.isFullscreen && layers.pageQuestion != null) _commands.trySend(BrowserCommand.ExitFullscreen)
    }

    /** Le D-pad pilote désormais la barre d'outils (aussi appelé par « maintenir Haut », #8). */
    fun enterInterfaceMode() {
        _layers.update { it.copy(mode = BrowserMode.Interface) }
    }

    /** Le D-pad pilote de nouveau la page. */
    fun exitInterfaceMode() {
        _layers.update { it.copy(mode = BrowserMode.Page) }
        showCursorHelp()
    }

    /** L'aide du mode curseur s'affiche à chaque retour dans la page, puis s'efface seule après [CURSOR_HELP_DURATION]. */
    private fun showCursorHelp() {
        cursorHelpJob?.cancel()
        cursorHelpJob = viewModelScope.launch {
            _isCursorHelpRequested.value = true
            delay(CURSOR_HELP_DURATION)
            _isCursorHelpRequested.value = false
        }
    }

    /**
     * Flèche Haut dans la page. Si elle ne peut plus défiler vers le haut ([canScrollUp] faux), elle
     * ouvre le mode interface. Renvoie `true` si l'événement est consommé (sinon la page le reçoit).
     *
     * Sur une erreur ou un avertissement, Haut remonte d'abord dans l'écran ([moveFocusUp], `false` sur sa première
     * ligne) ; le défilement de la page cachée dessous ne compte pas.
     */
    fun onDpadUp(canScrollUp: Boolean, moveFocusUp: () -> Boolean = { false }): Boolean {
        val layers = _layers.value
        val isPageMode = !layers.isInterfaceMode && !layers.isOverlayOpen
        if (!isPageMode) return false
        val isErrorShown = _pageState.value is PageState.Error
        if (isErrorShown && moveFocusUp()) return true
        val shouldEnterInterface = isErrorShown || !canScrollUp
        if (shouldEnterInterface) enterInterfaceMode()
        return shouldEnterInterface
    }

    /** Flèche Bas dans la barre d'outils : retour à la page. Renvoie `true` si consommé. */
    fun onDpadDown(): Boolean {
        val layers = _layers.value
        val shouldReturnToPage = layers.isInterfaceMode && !layers.isOverlayOpen
        if (shouldReturnToPage) exitInterfaceMode()
        return shouldReturnToPage
    }

    /**
     * Touche « confort » de la télécommande ([RemoteKeyMap]), appui initial ou répétition. Renvoie `true` si elle
     * est consommée. Sous une surcouche (saisie, menu, historique, plein écran) rien n'est pris : le chiffre tapé
     * dans la saisie reste un chiffre, et la page dessous ne bouge pas. De même quand un champ de saisie de la page
     * a le focus ([isPageTextFieldFocused]) : chiffres, Recherche et Chaîne lui reviennent
     * ([RemoteAction.yieldsToPageTextField]). Le réveil de l'interface masquée est décidé avant ([onRemoteKey]) :
     * ces touches ne le contournent pas.
     */
    fun onRemoteAction(action: RemoteAction, isRepeat: Boolean, isPageTextFieldFocused: Boolean = false): Boolean {
        val isOverlayOpen = _layers.value.isOverlayOpen
        val isLeftToPageTextField = isPageAwaitingText(isPageTextFieldFocused) && action.yieldsToPageTextField
        if (isOverlayOpen || isLeftToPageTextField) return false
        if (isRepeat && !action.repeatsWhenHeld) return true
        when (action) {
            is RemoteAction.ScrollPage -> if (isPageDisplayed) _commands.trySend(BrowserCommand.ScrollPage(action.direction))
            is RemoteAction.Media -> if (isPageDisplayed) _commands.trySend(BrowserCommand.Media(action.command))
            RemoteAction.OpenSearch -> openAddressInput()
            RemoteAction.OpenMenu -> openMenu()
            is RemoteAction.OpenFavorite -> openFavorite(action.position)
        }
        return true
    }

    /** Favori de rang [position] (1 = premier de l'accueil) ; sans favori à ce rang, rien ne se passe. */
    private fun openFavorite(position: Int) {
        viewModelScope.launch {
            val stored = bookmarks.getBookmarks().first { it !is Resource.Loading }
            val favorite = (stored as? Resource.Success)?.data?.getOrNull(position - 1) ?: return@launch
            _layers.update { it.copy(mode = BrowserMode.Page) }
            showCursorHelp()
            load(favorite.url)
        }
    }

    /** Touche Menu de la télécommande : ouvre le mode interface. Renvoie `true` si consommé. */
    fun onMenuKey(): Boolean {
        if (_layers.value.isOverlayOpen) return false
        enterInterfaceMode()
        return true
    }

    /** La page est passée en plein écran vidéo (la vue détient la View du lecteur). */
    fun onFullscreenShown() {
        _layers.update { it.copy(isFullscreen = true) }
        leaveVideoForQuestion()
    }

    /** Le plein écran est terminé (sortie demandée par Retour ou par la page elle-même). */
    fun onFullscreenHidden() {
        _layers.update { it.copy(isFullscreen = false) }
    }

    /** Bouton Menu de la barre : sans effet sous une autre surcouche (saisie, plein écran vidéo). */
    fun openMenu() {
        if (_layers.value.isOverlayOpen) return
        _layers.update { it.copy(isMenuOpen = true) }
    }

    fun closeMenu() {
        _layers.update { it.copy(isMenuOpen = false) }
    }

    /** « Historique » du menu : l'écran Historique remplace le menu, au-dessus de la page restée vivante dessous. */
    fun openHistory() {
        val isPageInFullscreen = _layers.value.isFullscreen
        if (isPageInFullscreen) return
        _layers.update { it.copy(isMenuOpen = false, isHistoryOpen = true) }
    }

    /** Retour ou bouton retour de l'Historique : la page est intacte, l'écran rend le focus (cf. BrowserFocus). */
    fun closeHistory() {
        _layers.update { it.copy(isHistoryOpen = false) }
    }

    /**
     * « Tout effacer » dans l'Historique : la page reste ouverte dessous, mais ni un titre tardif ni la fin de son
     * chargement ne la remettent dans l'historique ou la dernière page. Vaut jusqu'à la prochaine navigation.
     */
    fun forgetOpenPage() {
        isPageForgotten = true
        lastPage.forget()
    }

    /**
     * Page choisie dans l'Historique : chargée dans la même WebView, par le même chemin que toute adresse
     * ([load]) — donc avec les règles de sécurité habituelles (avertissement HTTP sans exception…).
     */
    fun onHistoryEntryChosen(url: String) {
        _layers.update { it.copy(isHistoryOpen = false, mode = BrowserMode.Page) }
        showCursorHelp()
        load(url)
    }

    fun goBack() {
        if (_canGoBack.value) goBackInHistory()
    }

    fun goForward() {
        if (!_canGoForward.value) return
        awaitHistoryPage(isGoingBack = false)
        _commands.trySend(BrowserCommand.GoForward)
    }

    /**
     * Actualiser ou, pendant le chargement, Arrêter : la page déjà validée reste telle quelle ; une navigation encore en
     * attente rend la page d'avant ([cancelNavigation]). Un rechargement laisse le moteur l'annoncer (la page reste
     * visible sous la barre de progression) ; après une erreur, on recharge l'adresse via [retry] puisque la WebView
     * n'affiche pas de vraie page.
     */
    fun onReloadOrStop() {
        when (val state = _pageState.value) {
            is PageState.Loading -> {
                if (pendingNavigation != null) return cancelNavigation()
                _commands.trySend(BrowserCommand.Stop)
                // Selon ce qu'il restait à charger, le moteur n'annonce pas toujours la fin : on clôt le chargement ici.
                _pageState.value = PageState.Loaded(state.site)
            }
            is PageState.Error -> retry()
            is PageState.Loaded -> {
                pageQuestions.forgetRefusals()
                _commands.trySend(BrowserCommand.Reload)
            }
        }
    }

    /** « Accueil » du menu : quitte le navigateur (la WebView et son historique sont libérés avec l'écran). */
    fun goHome() {
        _commands.trySend(BrowserCommand.GoHome)
    }

    /**
     * Favori, depuis la barre ou le menu : retire la page courante si le stockage dit qu'elle l'est déjà, sinon l'ajoute
     * sous son titre. Un échec est signalé par [BrowserNotice.BookmarkFailed] ; l'étoile reste sur l'état réel.
     */
    fun toggleBookmark() {
        val url = _pageUrl.value
        // Titre de la page que la WebView affiche : pas celui de l'adresse en attente ou en échec qui la recouvre.
        val title = BookmarkUrl.titleOf(url, pageTitle = if (url == intactPageUrl) pageTitle else "")
        viewModelScope.launch {
            val current = bookmarks.isBookmarked(url).first { it !is Resource.Loading }
            val isAlreadyBookmarked = current is Resource.Success && current.data
            val result = if (isAlreadyBookmarked) bookmarks.remove(url) else bookmarks.add(url, title)
            if (result is Resource.Error) showNotice(BrowserNotice.BookmarkFailed)
        }
    }

    /**
     * Le menu a coupé ou remis le bloqueur pour le site ([isEnabled]), et le moteur l'applique déjà. La page garde ce qui y a
     * été bloqué ou masqué : elle est rechargée, le menu se ferme et un message dit ce qui est fait, à mesure que ça l'est
     * ([onAdBlockRefresh]). En cas d'échec, rien d'autre qu'un message.
     */
    fun onAdBlockToggled(isEnabled: Boolean, result: Resource<Unit>) {
        if (result is Resource.Error) return showNotice(BrowserNotice.AdBlockFailed)
        closeMenu()
        // Adresse en attente sous son voile : elle arrivera avec le nouveau réglage, et recharger rendrait la page d'avant.
        val isPageStillAwaited = _pageState.value.isVeiled && pendingNavigation != null
        val isPageToRefresh = isPageDisplayed && !isPageStillAwaited
        val refresh = if (isPageToRefresh) PageRefresh.Requested else PageRefresh.None
        showNotice(BrowserNotice.AdBlockChanged(isEnabled, siteLabelOf(_pageUrl.value), refresh))
        when {
            isPageToRefresh -> _commands.trySend(BrowserCommand.Reload)
            !isPageDisplayed -> retry()
        }
    }

    /**
     * L'actualisation demandée par le bloqueur a abouti, ou est refusée : son message le dit. `false` s'il n'en attend aucune
     * (Actualiser), ou s'est déjà effacé.
     */
    private fun onAdBlockRefresh(result: PageRefresh): Boolean {
        val change = _notice.value as? BrowserNotice.AdBlockChanged
        if (change?.refresh != PageRefresh.Requested) return false
        showNotice(change.copy(refresh = result))
        return true
    }

    /** Actualiser et le bloqueur demandent le même rechargement ; seul le moteur sait que la page vient d'un formulaire. */
    override fun onFormResubmissionRefused() {
        val isSaidByAdBlock = onAdBlockRefresh(PageRefresh.RefusedForForm)
        if (!isSaidByAdBlock) showNotice(BrowserNotice.FormNotResent)
    }

    /**
     * Zoom choisi dans le menu pour le site de la page : ferme le menu (la page et le message restent visibles),
     * applique le niveau tout de suite (sans recharger) et le mémorise pour l'hôte exact, sauf si c'est le niveau
     * par défaut des Réglages, qui retire l'exception du site. Le message dit ce qui a été fait.
     */
    fun selectPageZoom(zoom: PageZoom) {
        closeMenu()
        val host = SiteHost.of(_pageUrl.value)
        if (host == null) {
            showNotice(BrowserNotice.SettingFailed)
            return
        }
        val isDefault = zoom == defaultZoom.value
        viewModelScope.launch {
            val result = if (isDefault) siteZooms.remove(host) else siteZooms.set(host, zoom)
            val notice = when {
                result is Resource.Error -> BrowserNotice.SettingFailed
                isDefault -> BrowserNotice.ZoomReset(zoom, host)
                else -> BrowserNotice.ZoomSaved(zoom, host)
            }
            showNotice(notice)
        }
    }

    /**
     * « Navigation » du menu : bascule curseur ↔ éléments pour le site de la page, ferme le menu (la page et le
     * message restent visibles) et mémorise le mode pour l'hôte exact. Le message dit le mode obtenu ; si
     * l'écriture échoue, le mode reste celui d'avant et le message le dit.
     */
    fun toggleNavigationMode() {
        closeMenu()
        showCursorHelp()
        val host = SiteHost.of(_pageUrl.value)
        if (host == null) {
            showNotice(BrowserNotice.SettingFailed)
            return
        }
        val target = navigationMode.value.other
        viewModelScope.launch {
            val notice = when (navigationModes.set(host, target)) {
                is Resource.Error -> BrowserNotice.SettingFailed
                else -> BrowserNotice.NavigationModeChanged(target, host)
            }
            showNotice(notice)
        }
    }

    /**
     * Touche du D-pad ou OK en navigation par éléments ([ElementKeys]). Hors de ce mode ([BrowserHud.isElementsActive] :
     * curseur, surcouche, mode interface, écran d'erreur, plein écran) rien n'est pris : [ElementKeyAction.PassThrough].
     * « Haut » maintenu ouvre la barre ici même et la touche est prise ([ElementKeyAction.Ignore]).
     */
    fun onElementKey(
        key: PadKey,
        phase: KeyPhase,
        isTextFieldFocused: Boolean,
    ): ElementKeyAction {
        if (!currentHud().isElementsActive) return ElementKeyAction.PassThrough
        val isAwaitingText = isPageAwaitingText(isTextFieldFocused)
        val action = elementKeys.actionFor(key, phase, isAwaitingText)
        if (action is ElementKeyAction.Send || action == ElementKeyAction.OpenKeyboard) pageTextFocus.onPageInteraction()
        if (action == ElementKeyAction.OpenInterface) {
            enterInterfaceMode()
            return ElementKeyAction.Ignore
        }
        return action
    }

    private fun showNotice(notice: BrowserNotice) {
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch {
            _notice.value = notice
            delay(NOTICE_DURATION)
            _notice.value = null
        }
    }

    /** Ouvre la saisie par-dessus la page, pré-remplie avec son adresse (OK sur le champ d'adresse, #7). */
    fun openAddressInput() {
        val request = SearchRequest(SearchMode.Browse, initialText = _pageUrl.value)
        _layers.update { it.copy(addressInput = request) }
    }

    /** Ferme la saisie sans rien charger : la page est intacte, l'écran rend le focus (cf. BrowserFocus). */
    fun closeAddressInput() {
        _layers.update { it.copy(addressInput = null) }
    }

    /** Adresse ou recherche validée dans la saisie : chargée dans la même WebView (historique conservé). */
    fun onAddressChosen(url: String) {
        _layers.update { it.copy(addressInput = null, mode = BrowserMode.Page) }
        showCursorHelp()
        load(url)
    }

    /**
     * Le curseur a pris [key] (cf. `PageKeyHandler`). OK est un clic dans la page, qui a pu focaliser un champ :
     * l'état d'IME du moteur redevient fiable ([PageTextFocus]). Un déplacement du pointeur ne change rien.
     */
    fun onCursorKeyConsumed(key: PadKey?) {
        if (key == PadKey.Ok) pageTextFocus.onPageInteraction()
    }

    /**
     * Seule lecture du « champ de saisie de la page focalisé », pour les touches de la table ([onRemoteAction],
     * garde [RemoteAction.yieldsToPageTextField]) comme pour le mode éléments ([onElementKey]) : la réponse du moteur
     * ([isEditorFocusedInEngine]) n'est crue que si une page est affichée et que son état d'IME n'est pas périmé.
     */
    private fun isPageAwaitingText(isEditorFocusedInEngine: Boolean): Boolean =
        pageTextFocus.isTextFieldFocused(isEditorFocusedInEngine, isPageDisplayed)

    /** Une page est affichée, pas un écran d'erreur ou d'avertissement. */
    private val isPageDisplayed: Boolean
        get() = _pageState.value !is PageState.Error

    /** La page que la WebView affiche n'a pas fini de charger, même si une autre navigation a été demandée depuis. */
    private val isShownPageLoading: Boolean
        get() = pendingNavigation?.isShownPageLoading ?: (_pageState.value is PageState.Loading && committedUrl != null)

    /**
     * Lien suivi, ou redirection d'une navigation déjà en attente : la progression s'affiche tout de suite, au-dessus de la
     * page encore visible. Son adresse et son cadenas ne changent qu'à la validation ([onPageStarted]). Un nouveau lien
     * remplace l'attente en cours : suivi pendant un Retour lent, il s'annule comme tout lien ([PendingNavigation.isGoingBack]).
     */
    override fun onNavigationRequested(url: String, isRedirect: Boolean, hasGesture: Boolean) {
        val state = _pageState.value
        // Page qui navigue d'elle-même sous une erreur ou un avertissement : l'écran ne parle pas d'elle.
        if (state is PageState.Error) return
        val pending = pendingNavigation ?: PendingNavigation(isShownPageLoading = isShownPageLoading)
        pendingNavigation = pending.leadingTo(url, isRedirect, hasGesture)
        showLoadingOverPage()
    }

    private fun showLoadingOverPage(progress: Int = 0) {
        val page = _pageState.value as? PageState.Loaded ?: return
        _pageState.value = PageState.Loading(page.site, progress / 100f, isPageShown = true)
    }

    override fun onPageStarted(url: String) {
        pageQuestions.onNewPage()
        pendingNavigation = null
        pageTextFocus.onPageInteraction()
        pageTitle = ""
        recordedUrl = null
        isPageForgotten = false
        if (isSameAddress(url, _pageUrl.value)) onAdBlockRefresh(PageRefresh.Done)
        _pageUrl.value = url
        val host = SiteHost.of(url)
        _unverifiedCertificateHosts.update { hosts -> hosts.filter { it == host }.toSet() }
        if (host != announcedInsecureHost) announcedInsecureHost = null
        announceInsecureHttp(url, host)
        val isPageShown = when (val state = _pageState.value) {
            is PageState.Loaded -> true
            is PageState.Loading -> state.isPageShown
            is PageState.Error -> false
        }
        _pageState.value = PageState.Loading(siteLabelOf(url), progress = 0f, isPageShown = isPageShown)
    }

    override fun onUrlChanged(url: String, canGoBack: Boolean, canGoForward: Boolean) {
        val state = _pageState.value
        val pending = pendingNavigation
        val isOtherPage = url != _pageUrl.value && url != committedUrl
        val isOtherAddressAwaited = pending != null && committedUrl != null && !isSameAddress(url, pending.url)
        val isPageCovered = state is PageState.Error || (state.isVeiled && isOtherAddressAwaited)
        val isNewAddress = url != recordedUrl
        val previousUrl = committedUrl
        committedUrl = url
        isCommittedPageEmpty = state is PageState.Error && isSameAddress(url, failedUrl)
        urlBehindFailure = when {
            !isCommittedPageEmpty -> null
            // Réessayée, encore en échec : elle garde sa place dans l'historique.
            isSameAddress(url, previousUrl) -> urlBehindFailure
            // Atteinte par Retour : la page quittée est devant elle, pas derrière.
            canGoForward -> null
            else -> previousUrl
        }
        lostPageUrl = null
        if (isOtherPage) isPageForgotten = false
        _canGoBack.value = canGoBack
        _canGoForward.value = canGoForward
        // Page recouverte (erreur, voile d'une autre adresse) qui change d'adresse d'elle-même : l'écran ne parle pas d'elle.
        if (isPageCovered) {
            if (isNewAddress) recordedUrl = null
            return
        }
        _pageUrl.value = url
        // Validée sans nouveau document (ancre, page précédente d'un site monopage). Sinon un lien attend toujours sa réponse.
        val isValidated = state.isVeiled || state is PageState.Loaded
        if (isValidated) pendingNavigation = null
        // Navigation interne d'une page déjà affichée (`pushState`, YouTube…) : pas de nouveau chargement, donc pas
        // d'onPageFinished. Un chargement en cours sera enregistré à sa fin ; une erreur ou un avertissement, jamais.
        val isShownPageLoaded = state is PageState.Loaded || pendingNavigation?.isShownPageLoading == false
        if (isShownPageLoaded && isNewAddress && !isPageForgotten) {
            lastPage.onAddressChanged(url)
            recordVisit(url)
        }
        // L'adresse est validée par le moteur : la page courante est celle de la navigation (cache, redirection,
        // même adresse), il n'y a plus de raison de la masquer si `onPageCommitVisible` n'est pas venu.
        _pageState.update { it.revealedByCommit() }
    }

    /**
     * Le moteur annonce sa progression dès qu'il demande une page au serveur, y compris pour ce qui ne passe pas par
     * [onNavigationRequested] (Précédent, Actualiser, formulaire). Tant qu'une navigation attend, il n'annonce 100 % que
     * si elle s'arrête sans page.
     */
    override fun onProgressChanged(progress: Int) {
        if (pendingNavigation?.isStaleEnd(progress) == true) return
        val isOver = progress >= 100
        if (!isOver) pendingNavigation = pendingNavigation?.onLoadingAnnounced()
        when (val state = _pageState.value) {
            is PageState.Loaded -> if (isOver) pendingNavigation = null else announceLoading(progress)
            is PageState.Loading -> when {
                pendingNavigation == null -> _pageState.value = state.withProgress(progress)
                isOver -> abandonNavigation()
                // La page validée est toujours celle d'avant : sa progression ne lève jamais le voile d'une autre adresse.
                else -> _pageState.value = state.copy(progress = state.withProgress(progress).progress)
            }
            is PageState.Error -> Unit
        }
    }

    /**
     * Une page chargée se remet à travailler : navigation, ou simple changement d'adresse d'un site monopage, qui annonce
     * 10 % puis 100 % aussitôt. Sans [ANNOUNCE_DELAY], la barre clignoterait et l'interface masquée reviendrait à chacun.
     */
    private fun announceLoading(progress: Int) {
        val isAlreadyAwaited = pendingNavigation != null && announceJob?.isActive == true
        if (isAlreadyAwaited) return
        pendingNavigation = pendingNavigation ?: PendingNavigation()
        announceJob?.cancel()
        announceJob = viewModelScope.launch {
            delay(ANNOUNCE_DELAY)
            if (pendingNavigation != null) showLoadingOverPage(progress)
        }
    }

    /**
     * Premier rendu visible : le voile de chargement se retire, la progression continue jusqu'à [onPageFinished].
     * Seul un chargement validé est concerné : un avertissement ou une erreur (page HTTP / certificat refusés)
     * n'a rien de visible à révéler, et le voile n'est jamais retiré sous eux. Tant que la navigation attend, le rendu
     * annoncé est celui de la page d'avant.
     */
    override fun onPageCommitVisible(url: String) {
        val state = _pageState.value
        val isAwaitingPage = pendingNavigation != null
        if (state is PageState.Loading && !isAwaitingPage) {
            _pageState.value = state.copy(isPageShown = true)
        }
    }

    /**
     * Chromium « termine » aussi une adresse qu'il abandonne (remplacée par une autre, arrêtée, réponse sans page) : seule
     * la fin de la page que la WebView affiche en fait une page chargée et l'enregistre. Celle d'une navigation en attente
     * n'y met pas fin : elle peut venir de la demande qu'elle a remplacée (double OK). L'abandon se lit à 100 %.
     */
    override fun onPageFinished(url: String) {
        val state = _pageState.value
        // Après une erreur, WebView termine quand même « la page » (sa page d'erreur interne).
        if (state is PageState.Error) return
        val pending = pendingNavigation.takeIf { state is PageState.Loading }
        when {
            pending == null -> if (isSameAddress(url, _pageUrl.value)) {
                _pageState.value = PageState.Loaded(siteLabelOf(url))
                recordLoadedPage(url)
            }
            pending.isEndOfShownPage(url, committedUrl) -> {
                pendingNavigation = pending.copy(isShownPageLoading = false)
                recordLoadedPage(url)
            }
        }
    }

    private fun recordLoadedPage(url: String) {
        if (isPageForgotten) return
        lastPage.onPageLoaded(url)
        recordVisit(url)
    }

    override fun onTitleChanged(title: String) {
        // Titre répété par la page : rien de neuf à écrire.
        if (title == pageTitle) return
        pageTitle = title
        // Titre arrivé après la fin du chargement : il complète la visite déjà enregistrée.
        recordedUrl?.let(::recordVisit)
    }

    /** Enregistre la page affichée (écriture hors thread principal, échec sans conséquence pour la navigation). */
    private fun recordVisit(url: String) {
        if (isPageForgotten) return
        recordedUrl = url
        val title = pageTitle
        viewModelScope.launch { pageVisits.recordVisit(url, title) }
    }

    override fun onLoadError(error: WebLoadError) {
        pageQuestions.closeAll()
        isAbandonedWithoutPage = false
        recordedUrl = null
        pendingNavigation = null
        failedUrl = error.url ?: _pageUrl.value
        if (isSameAddress(failedUrl, committedUrl)) isCommittedPageEmpty = true
        // L'écran parle de la page en échec : la barre, Actualiser et le menu aussi. Retour rend l'adresse de la page dessous.
        _pageUrl.value = failedUrl
        setWarningOptionsOpen(false)
        pageTextFocus.onPageCovered()
        _pageState.value = PageState.Error(siteLabelOf(failedUrl), error.cause, error.warning)
    }

    /**
     * Fichier ou lien vers une autre application : la page affichée reste, un message bref l'explique. L'écran d'erreur ne
     * sert que si aucune page n'est là pour revenir (adresse ouverte directement). Une page qui tente seule d'ouvrir une
     * application, sans geste de l'utilisateur, ne dit rien.
     */
    override fun onContentRefused(content: RefusedContent, hasGesture: Boolean) {
        // Le moteur a pu annoncer l'arrêt (100 %) avant sa cause : l'écran d'erreur déjà affiché dit alors pourquoi.
        if (isAbandonedWithoutPage) return onLoadError(WebLoadError(_pageUrl.value, content.errorCause))
        val isAddressAwaited = pendingNavigation != null && _pageState.value.isVeiled
        val isExpectedByUser = isAddressAwaited || hasGesture
        if (!isPageDisplayed || !isExpectedByUser) return
        if (pendingNavigation != null) abandonNavigation(content.errorCause)
        if (isPageDisplayed) showNotice(BrowserNotice.ContentRefused(content))
    }

    /**
     * La page n'a pas bougé, mais une navigation en attente est perdue : le moteur l'a remplacée par le pop-up avant de demander.
     * Un lien est relancé, une seule fois ; le reste (adresse saisie, formulaire, Retour) laisse la place à la page d'avant. Rien
     * à dire sous un écran d'erreur.
     */
    override fun onAdPopupRefused(url: String) {
        if (!isPageDisplayed) return
        val isLinkRelaunched = relaunchLink()
        if (!isLinkRelaunched && pendingNavigation != null) abandonNavigation()
        if (isPageDisplayed) showNotice(BrowserNotice.AdPopupRefused(siteLabelOf(url)))
    }

    /** Redemande au moteur le lien qu'il a perdu, sans voile ni remise à zéro : pour l'utilisateur, son clic suit son cours. */
    private fun relaunchLink(): Boolean {
        val pending = pendingNavigation
        val url = pending?.urlToRelaunch ?: return false
        val isAllowed = freshStateFor(url) is PageState.Loading
        if (!isAllowed) return false
        pageQuestions.onNavigationAbandoned()
        pendingNavigation = pending.copy(relaunch = Relaunch.Requested)
        _commands.trySend(BrowserCommand.Load(url))
        return true
    }

    override fun onUnverifiedCertificateAccepted(url: String) {
        val host = SiteHost.of(url) ?: return
        _unverifiedCertificateHosts.update { it + host }
        if (host != announcedInsecureHost) {
            announcedInsecureHost = host
            showNotice(BrowserNotice.UnverifiedCertificateShown)
        }
    }

    /** Un seul message « non sécurisé » par site : une page HTTP affichée par exception le dit à l'ouverture. */
    private fun announceInsecureHttp(url: String, host: String?) {
        val isInsecure = url.trim().startsWith("http://", ignoreCase = true)
        if (!isInsecure) return
        if (host == null || host == announcedInsecureHost) return
        announcedInsecureHost = host
        showNotice(BrowserNotice.InsecureHttpShown)
    }

    /**
     * Chemin de toute adresse ouverte par l'app : `loadUrl` contourne `shouldOverrideUrlLoading`, la politique est donc appliquée
     * ici ([freshStateFor]), comme dans [relaunchLink].
     */
    private fun load(url: String) {
        // Déjà demandée (favori appelé deux fois) : la redemander annulerait la première, dont la fin tromperait l'écran.
        if (pendingNavigation?.url == url && _pageState.value.isVeiled) return
        pageQuestions.closeAll()
        pageQuestions.forgetRefusals()
        val state = freshStateFor(url)
        val isAllowed = state is PageState.Loading
        // WebView en cours de remplacement : c'est la neuve qui chargera la page ([onWebViewReady]).
        val isSent = isAllowed && !isWebViewLost
        // Rien ne remplace dans le moteur la navigation en attente : sans arrêt, sa page chasserait l'avertissement.
        if (!isAllowed && pendingNavigation != null) _commands.trySend(BrowserCommand.Stop)
        pendingNavigation = if (isSent) PendingNavigation(url, isShownPageLoading) else null
        isAbandonedWithoutPage = false
        _pageUrl.value = url
        failedUrl = url
        setWarningOptionsOpen(false)
        if (!isAllowed) pageTextFocus.onPageCovered()
        _pageState.value = state
        if (isSent) _commands.trySend(BrowserCommand.Load(url))
    }

    private fun freshStateFor(url: String): PageState {
        val site = siteLabelOf(url)
        return when (val decision = WebNavigationPolicy.navigationOf(url, isMainFrame = true, securityExceptions)) {
            NavigationDecision.Allow -> PageState.Loading(site, progress = 0f)
            NavigationDecision.Refuse -> PageState.Error(site, LoadErrorCause.Unknown)
            is NavigationDecision.WarnHttp -> PageState.Error(site, LoadErrorCause.Unknown, decision.warningFor(url))
        }
    }

    /** L'écran est quitté : l'adresse d'un site monopage encore en attente est la dernière page. */
    override fun onCleared() {
        pageQuestions.closeAll()
        lastPage.flush()
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        val NOTICE_DURATION = 4.seconds
        val CURSOR_HELP_DURATION = 8.seconds
        val OFF_SCREEN_LOSS_GRACE = 3.seconds
        val ANNOUNCE_DELAY = 300.milliseconds
    }
}
