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
import com.openctv.browser.core.webview.ProtectedMediaRequest
import com.openctv.browser.core.webview.RefusedContent
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.core.webview.WebPageListener
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.core.zoom.PageZoomContract
import com.openctv.browser.core.zoom.effectiveZoom
import com.openctv.browser.features.bookmarks.domain.BookmarkUrl
import com.openctv.browser.features.bookmarks.domain.BookmarksContract
import com.openctv.browser.features.browser.domain.BackAction
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.BrowserHud
import com.openctv.browser.features.browser.domain.BrowserLayers
import com.openctv.browser.features.browser.domain.BrowserMode
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.ElementKeyAction
import com.openctv.browser.features.browser.domain.ElementKeys
import com.openctv.browser.features.browser.domain.HudAutoHide
import com.openctv.browser.features.browser.domain.KeyPhase
import com.openctv.browser.features.browser.domain.LastPageRecorder
import com.openctv.browser.features.browser.domain.PadKey
import com.openctv.browser.features.browser.domain.PageQuestion
import com.openctv.browser.features.browser.domain.PageQuestions
import com.openctv.browser.features.browser.domain.PageSession
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.domain.RemoteKey
import com.openctv.browser.features.browser.domain.RevealKeyGuard
import com.openctv.browser.features.browser.domain.TimedMessage
import com.openctv.browser.features.browser.domain.ToolbarState
import com.openctv.browser.features.browser.domain.backAction
import com.openctv.browser.features.browser.domain.browserHudOf
import com.openctv.browser.features.browser.domain.isVeiled
import com.openctv.browser.features.browser.domain.toolbarStateOf
import com.openctv.browser.features.search.domain.SearchMode
import com.openctv.browser.features.search.domain.SearchRequest
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Navigateur vu par l'écran : aiguille les touches, tient les surcouches ([layers]), l'interface ([hud], [toolbar]) et les choix par
 * site ; la page ouverte et sa navigation reviennent à [PageSession].
 *
 * Aucun paramètre par défaut : un oubli de câblage dans la racine de composition ne compile pas.
 */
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
    pageVisits: PageVisitsContract,
    /** Sites passés en navigation par éléments ; les autres sont au curseur. */
    private val navigationModes: NavigationModeContract,
) : ViewModel(), WebPageListener {
    private val _commands = Channel<BrowserCommand>(Channel.BUFFERED)

    /** Ordres à la vue, vérifiés au moment où elle les exécute ([PageSession.onCommandDue]). */
    val commands: Flow<BrowserCommand> = _commands.receiveAsFlow().filter { page.onCommandDue(it) }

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

    private val notices = TimedMessage<BrowserNotice>(viewModelScope, NOTICE_DURATION)

    /** Message bref (échec d'un favori…), effacé seul après [NOTICE_DURATION]. `null` = aucun. */
    val notice: StateFlow<BrowserNotice?> get() = notices.current

    /** Aide du mode curseur, demandée dès l'ouverture ([showCursorHelp]). */
    private val cursorHelp = TimedMessage<Unit>(viewModelScope, CURSOR_HELP_DURATION).apply { show(Unit) }

    /** Page ouverte et sa navigation : les événements du moteur lui sont transmis tels quels (fin de cette classe). */
    private val page = PageSession(
        initialUrl = initialUrl,
        scope = viewModelScope,
        onPageVisited = onPageVisited,
        securityExceptions = securityExceptions,
        pageVisits = pageVisits,
        pageQuestions = pageQuestions,
        notices = notices,
        closeWarningOptions = { setWarningOptionsOpen(false) },
        send = { _commands.trySend(it) },
    )

    /** Adresse dont parle l'écran ([PageSession.pageUrl]) : cadenas, favori, zoom et mode de navigation en découlent. */
    val pageUrl: StateFlow<String> = page.pageUrl
    val pageState: StateFlow<PageState> = page.pageState

    /** Change quand la WebView doit être remplacée ([onRendererGone]) : la vue en crée une neuve, puis [onWebViewReady]. */
    val webViewGeneration: StateFlow<Int> = page.webViewGeneration

    /**
     * Zoom de la page affichée : celui de son hôte exact, sinon celui des Réglages. Suit la page (redirection,
     * lien vers un autre site) ; la vue l'applique à sa WebView sans la recharger.
     */
    val pageZoom: StateFlow<PageZoom> = combine(pageUrl, siteZooms.sites, defaultZoom) { url, sites, default ->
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
    val navigationMode: StateFlow<NavigationMode> = combine(pageUrl, navigationModes.elementHosts) { url, hosts ->
        navigationModeOf(url, (hosts as? Resource.Success)?.data.orEmpty())
    }.distinctUntilChanged().stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        navigationModeOf(initialUrl, (navigationModes.elementHosts.value as? Resource.Success)?.data.orEmpty()),
    )

    private val autoHide = HudAutoHide(viewModelScope, hudHideDelay)
    private val revealKeys = RevealKeyGuard()
    private val elementKeys = ElementKeys()

    /** Barre d'outils, aide et pointeur affichés par-dessus la page (masqués à l'inactivité, cf. [HudAutoHide]). */
    val hud: StateFlow<BrowserHud> = combine(
        combine(_layers, pageState, cursorHelp.current, autoHide.isIdle, notices.current, ::HudInputs),
        navigationMode,
    ) { inputs, mode ->
        browserHudOf(
            inputs.layers, inputs.pageState, inputs.cursorHelp != null, inputs.isIdle,
            isNoticeShown = inputs.notice != null, navigationMode = mode,
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        currentHud(),
    )

    init {
        // Un changement de couche, d'état de la page (menu fermé, chargement fini…) ou de message bref (affiché,
        // effacé) compte comme une activité : l'interface ne se masque jamais juste après, le délai repart de zéro.
        viewModelScope.launch {
            val pageStateKind = pageState.map { it::class to it.isVeiled }.distinctUntilChanged()
            val isNoticeShown = notices.current.map { it != null }.distinctUntilChanged()
            combine(_layers, pageStateKind, isNoticeShown) { _, _, _ -> }.collect { autoHide.onUserActivity() }
        }
    }

    private fun currentHud() = browserHudOf(
        _layers.value, pageState.value, cursorHelp.current.value != null, autoHide.isIdle.value,
        isNoticeShown = notices.current.value != null, navigationMode = navigationMode.value,
    )

    private class HudInputs(
        val layers: BrowserLayers,
        val pageState: PageState,
        val cursorHelp: Unit?,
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
    private val isBookmarked: StateFlow<Boolean> = pageUrl
        .flatMapLatest { bookmarks.isBookmarked(it) }
        .map { resource -> resource is Resource.Success && resource.data }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    /** Contenu de la barre d'outils (boutons actifs, Actualiser/Arrêter, adresse, favori). */
    val toolbar: StateFlow<ToolbarState> = combine(
        combine(pageState, pageUrl, page.unverifiedCertificateHosts, ::Triple),
        combine(page.canGoBack, page.canGoForward, isBookmarked, ::Triple),
    ) { (pageState, pageUrl, unverifiedHosts), (canGoBack, canGoForward, isBookmarked) ->
        val unverifiedHost = SiteHost.of(pageUrl).takeIf { it in unverifiedHosts }
        toolbarStateOf(pageState, pageUrl, canGoBack, canGoForward, isBookmarked, unverifiedHost)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        toolbarStateOf(pageState.value, initialUrl, false, false, false),
    )

    // Ce que l'écran dit ou demande à la page seule : les règles sont dans [PageSession].
    fun onWebViewReady() = page.onWebViewReady()
    fun onScreenHidden() = page.onScreenHidden()
    fun onScreenShown() = page.onScreenShown()
    fun retry() = page.retry()
    fun goBack() = page.goBack()
    fun goForward() = page.goForward()
    fun onReloadOrStop() = page.onReloadOrStop()
    fun continueDespiteWarning(isRemembered: Boolean) = page.continueDespiteWarning(isRemembered)
    fun forgetOpenPage() = page.forgetOpenPage()

    /**
     * Retour retire la couche la plus haute, ré-affiche la page restée sous un écran d'erreur, annule la navigation en
     * attente, recule dans l'historique, puis revient à l'accueil : la règle est dans [backAction], le ViewModel n'en
     * fournit que les faits.
     */
    fun onBack(canGoBack: Boolean) {
        autoHide.onUserActivity()
        when (_layers.value.backAction(canGoBack, page.pageUnderError, page.isNavigationCancelable)) {
            BackAction.DismissError -> page.showPreviousPage()
            BackAction.CancelLoading -> page.cancelNavigation()
            BackAction.ExitFullscreen -> _commands.trySend(BrowserCommand.ExitFullscreen)
            BackAction.CloseHistory -> closeHistory()
            BackAction.CloseAddressInput -> closeAddressInput()
            BackAction.CloseMenu -> closeMenu()
            BackAction.RefusePageQuestion -> refusePageQuestion()
            BackAction.ExitInterface -> exitInterfaceMode()
            BackAction.CollapseWarningOptions -> setWarningOptionsOpen(false)
            BackAction.GoBackInHistory -> page.goBackInHistory()
            BackAction.LeaveBrowser -> _commands.trySend(BrowserCommand.Close)
        }
    }

    /** « Options avancées » d'un avertissement de sécurité : déplie ou replie le panneau. */
    fun toggleWarningOptions() {
        val isWarningShown = (pageState.value as? PageState.Error)?.warning != null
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

    /** Vidéo protégée autorisée pour le site de [asked], jusqu'à la fermeture de l'app ou sur la TV si [isRemembered]. */
    fun allowProtectedMedia(asked: PageQuestion.ProtectedMedia, isRemembered: Boolean) {
        if (_layers.value.pageQuestion != asked) return
        viewModelScope.launch {
            val result = securityExceptions.allow(asked.site, isRemembered)
            if (result is Resource.Error) notices.show(BrowserNotice.SecurityExceptionNotSaved)
        }
        pageQuestions.grant(asked)
    }

    fun signIn(asked: PageQuestion.SignIn, user: String, password: String) = pageQuestions.signIn(asked, user, password)

    /** « Refuser », « Annuler » ou Retour. Sans son mot de passe, la page demandée laisse la place à celle d'avant. */
    fun refusePageQuestion() {
        when (val refused = pageQuestions.refuse()) {
            is PageQuestion.ProtectedMedia -> notices.show(BrowserNotice.ProtectedMediaRefused(refused.site.host))
            is PageQuestion.SignIn -> if (refused.isForPage) page.leaveProtectedPage()
            null -> Unit
        }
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
    private fun showCursorHelp() = cursorHelp.show(Unit)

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
        val isErrorShown = pageState.value is PageState.Error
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
        val isLeftToPageTextField = page.isAwaitingText(isPageTextFieldFocused) && action.yieldsToPageTextField
        if (isOverlayOpen || isLeftToPageTextField) return false
        if (isRepeat && !action.repeatsWhenHeld) return true
        when (action) {
            is RemoteAction.ScrollPage -> if (page.isPageDisplayed) _commands.trySend(BrowserCommand.ScrollPage(action.direction))
            is RemoteAction.Media -> if (page.isPageDisplayed) _commands.trySend(BrowserCommand.Media(action.command))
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
            page.load(favorite.url)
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
     * Page choisie dans l'Historique : chargée dans la même WebView, par le même chemin que toute adresse
     * ([PageSession.load]) — donc avec les règles de sécurité habituelles (avertissement HTTP sans exception…).
     */
    fun onHistoryEntryChosen(url: String) {
        _layers.update { it.copy(isHistoryOpen = false, mode = BrowserMode.Page) }
        showCursorHelp()
        page.load(url)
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
        val url = pageUrl.value
        val title = BookmarkUrl.titleOf(url, pageTitle = page.shownTitle)
        viewModelScope.launch {
            val current = bookmarks.isBookmarked(url).first { it !is Resource.Loading }
            val isAlreadyBookmarked = current is Resource.Success && current.data
            val result = if (isAlreadyBookmarked) bookmarks.remove(url) else bookmarks.add(url, title)
            if (result is Resource.Error) notices.show(BrowserNotice.BookmarkFailed)
        }
    }

    /**
     * Le menu a coupé ou remis le bloqueur pour le site ([isEnabled]), et le moteur l'applique déjà : le menu se ferme et la page
     * suit ([PageSession.onAdBlockChanged]). En cas d'échec, rien d'autre qu'un message.
     */
    fun onAdBlockToggled(isEnabled: Boolean, result: Resource<Unit>) {
        if (result is Resource.Error) return notices.show(BrowserNotice.AdBlockFailed)
        closeMenu()
        page.onAdBlockChanged(isEnabled)
    }

    /**
     * Zoom choisi dans le menu pour le site de la page : ferme le menu (la page et le message restent visibles),
     * applique le niveau tout de suite (sans recharger) et le mémorise pour l'hôte exact, sauf si c'est le niveau
     * par défaut des Réglages, qui retire l'exception du site. Le message dit ce qui a été fait.
     */
    fun selectPageZoom(zoom: PageZoom) {
        closeMenu()
        val host = SiteHost.of(pageUrl.value)
        if (host == null) {
            notices.show(BrowserNotice.SettingFailed)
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
            notices.show(notice)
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
        val host = SiteHost.of(pageUrl.value)
        if (host == null) {
            notices.show(BrowserNotice.SettingFailed)
            return
        }
        val target = navigationMode.value.other
        viewModelScope.launch {
            val notice = when (navigationModes.set(host, target)) {
                is Resource.Error -> BrowserNotice.SettingFailed
                else -> BrowserNotice.NavigationModeChanged(target, host)
            }
            notices.show(notice)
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
        val isAwaitingText = page.isAwaitingText(isTextFieldFocused)
        val action = elementKeys.actionFor(key, phase, isAwaitingText)
        if (action is ElementKeyAction.Send || action == ElementKeyAction.OpenKeyboard) page.onPageInteraction()
        if (action == ElementKeyAction.OpenInterface) {
            enterInterfaceMode()
            return ElementKeyAction.Ignore
        }
        return action
    }

    /** Ouvre la saisie par-dessus la page, pré-remplie avec son adresse (OK sur le champ d'adresse, #7). */
    fun openAddressInput() {
        val request = SearchRequest(SearchMode.Browse, initialText = pageUrl.value)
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
        page.load(url)
    }

    /**
     * Le curseur a pris [key] (cf. `PageKeyHandler`). OK est un clic dans la page ; un déplacement du pointeur ne change rien
     * ([PageSession.onPageInteraction]).
     */
    fun onCursorKeyConsumed(key: PadKey?) {
        if (key == PadKey.Ok) page.onPageInteraction()
    }

    /** Le moteur de rendu est mort ([PageSession.onRendererGone]) : la WebView neuve ne doit rien recevoir de l'ancienne. */
    override fun onRendererGone() {
        dropPageCommands()
        page.onRendererGone()
    }

    /** Les ordres en attente visaient la page morte : la WebView neuve ne doit pas les recevoir. */
    private fun dropPageCommands() {
        val pending = generateSequence { _commands.tryReceive().getOrNull() }.toList()
        pending.filterNot { it.targetsPage }.forEach { _commands.trySend(it) }
    }

    // Événements du moteur : la page seule les interprète. Écrits un par un, `WebPageListener by page` étant impossible : [page]
    // reçoit des éléments de ce ViewModel, qui n'existe pas encore quand Kotlin évalue une délégation.
    override fun onNavigationRequested(url: String, isRedirect: Boolean, hasGesture: Boolean) =
        page.onNavigationRequested(url, isRedirect, hasGesture)

    override fun onPageStarted(url: String) = page.onPageStarted(url)
    override fun onProgressChanged(progress: Int) = page.onProgressChanged(progress)
    override fun onPageFinished(url: String) = page.onPageFinished(url)
    override fun onPageCommitVisible(url: String) = page.onPageCommitVisible(url)
    override fun onLoadError(error: WebLoadError) = page.onLoadError(error)
    override fun onContentRefused(content: RefusedContent, hasGesture: Boolean) = page.onContentRefused(content, hasGesture)
    override fun onFormSent() = page.onFormSent()
    override fun onAdPopupRefused(url: String) = page.onAdPopupRefused(url)
    override fun onFormResubmissionRefused() = page.onFormResubmissionRefused()
    override fun onUnverifiedCertificateAccepted(url: String) = page.onUnverifiedCertificateAccepted(url)
    override fun onTitleChanged(title: String) = page.onTitleChanged(title)
    override fun onUrlChanged(url: String, canGoBack: Boolean, canGoForward: Boolean) =
        page.onUrlChanged(url, canGoBack, canGoForward)

    override fun onProtectedMediaRequested(request: ProtectedMediaRequest) = page.onProtectedMediaRequested(request)
    override fun onProtectedMediaWithdrawn(request: ProtectedMediaRequest) = page.onProtectedMediaWithdrawn(request)
    override fun onHttpAuthRequested(request: HttpAuthRequest) = page.onHttpAuthRequested(request)

    override fun onCleared() = page.onScreenClosed()

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        val NOTICE_DURATION = 4.seconds
        val CURSOR_HELP_DURATION = 8.seconds

        // Délais de la page, lus d'ici par les tests du navigateur.
        val OFF_SCREEN_LOSS_GRACE = PageSession.OFF_SCREEN_LOSS_GRACE
        val ANNOUNCE_DELAY = PageSession.ANNOUNCE_DELAY
        val RELAUNCH_DELAY = PageSession.RELAUNCH_DELAY
    }
}
