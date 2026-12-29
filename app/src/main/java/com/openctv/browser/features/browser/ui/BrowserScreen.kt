package com.openctv.browser.features.browser.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.DPadIcon
import com.openctv.browser.core.designsystem.KeyHint
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvSnackbar
import com.openctv.browser.core.designsystem.OpenCtvShapes
import com.openctv.browser.core.designsystem.OverscanSafeArea
import com.openctv.browser.core.navmode.NavigationMode
import com.openctv.browser.core.webview.LockedWebViewFactory
import com.openctv.browser.core.webview.PointerAwareWebView
import com.openctv.browser.core.webview.RefusedContent
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.PageRefresh
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.search.domain.SearchRequest

/**
 * Écran de navigation de [viewModel] (portée = la destination, cf. DestinationHost : un ViewModel neuf à
 * chaque ouverture). [onClose] : Retour depuis la première page, vers l'écran d'où l'on vient (accueil ou
 * Historique) ; [onHome] : « Accueil » (menu, écran d'erreur), toujours vers l'accueil.
 *
 * Le ViewModel décide, l'écran exécute. Chaque responsabilité a son fichier :
 * - couches (saisie, menu, question de la page, mode interface) et Retour : `domain/BrowserLayers.kt` ;
 * - interface affichée (barre, aide) : `domain/BrowserHud.kt` ;
 * - aiguillage des touches : [consumesKey] (`BrowserKeys.kt`) ;
 * - déplacements du focus : [rememberBrowserFocus] (`BrowserFocus.kt`) ;
 * - page, chargement, erreur : [BrowserContent] (`BrowserPage.kt`) ;
 * - questions de la page (vidéo protégée, mot de passe) : [PageQuestionPanel], décidées par `domain/PageQuestions.kt` ;
 * - vidéo plein écran : [BrowserFullscreen] (`BrowserFullscreen.kt`), ses touches : [FullscreenKeys].
 *
 * [addressInput] (saisie d'adresse), [menu] (contenu du menu, #10) et [history] (écran Historique, ouvert depuis le
 * menu) sont des surcouches fournies par la racine de composition : la WebView reste vivante dessous, et le focus
 * revient à l'élément qui les a ouvertes quand elles se ferment. [menu] et [history] doivent piéger le focus
 * (`focusTrap`) ; [history] traite Retour lui-même.
 *
 * Le curseur virtuel (#8) arrive par [pageKeys] (flèches et OK en mode page, avant la WebView) et par le slot
 * [cursor] (surcouche et injection des événements sur la WebView reçue ; `isActive` = le D-pad est dans la
 * page, sans surcouche ni erreur).
 */
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    webViewFactory: LockedWebViewFactory,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onHome: () -> Unit = onClose,
    addressInput: @Composable (SearchRequest) -> Unit = {},
    menu: @Composable () -> Unit = {},
    history: @Composable () -> Unit = {},
    pageKeys: PageKeyHandler = PageKeyHandler.None,
    cursor: @Composable (webView: PointerAwareWebView, isActive: Boolean, isVisible: Boolean) -> Unit = { _, _, _ -> },
) {
    val pageState by viewModel.pageState.collectAsStateWithLifecycle()
    val layers by viewModel.layers.collectAsStateWithLifecycle()
    val hud by viewModel.hud.collectAsStateWithLifecycle()
    val toolbarState by viewModel.toolbar.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val pageZoom by viewModel.pageZoom.collectAsStateWithLifecycle()
    // Remplacée à la reprise seulement : créée pendant la pause, elle manquerait `onPause` et tournerait en arrière-plan.
    val webViewGeneration by viewModel.webViewGeneration.collectAsStateWithLifecycle(minActiveState = Lifecycle.State.RESUMED)

    // Une seule WebView vivante : créée ici, détruite quand l'écran quitte la composition. Elle n'est remplacée que si
    // son moteur de rendu meurt (nouvelle génération) : tout ce qui en dépend ci-dessous a la WebView pour clé.
    val context = LocalContext.current
    // Le plein écran vidéo naît et meurt avec la WebView : rendu à la page avant sa destruction (WebViewLifecycle).
    // Créés ensemble : l'hôte plein écran est un client de la WebView, et ses touches pilotent
    // cette même WebView (résolue au moment de l'appui, donc après sa création).
    val backDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
    val (fullscreen, webView) = remember(webViewGeneration) {
        lateinit var created: PointerAwareWebView
        val presenter = context.findActivity()?.let { activity ->
            DecorFullscreenPresenter(activity, backDispatcher) { command, onNoVideo -> created.runMediaCommand(command, onNoVideo) }
        } ?: FullscreenPresenter.None
        val host = BrowserFullscreen(
            onShown = viewModel::onFullscreenShown,
            onHidden = viewModel::onFullscreenHidden,
            presenter = presenter,
        )
        created = webViewFactory.create(context, viewModel, host)
        host to created
    }
    WebViewLifecycle(webView, fullscreen)
    // Dès la pause, pas à l'arrêt : c'est là que la WebView, en pause aussi, perd la priorité de son moteur.
    LifecycleResumeEffect(viewModel) {
        viewModel.onScreenShown()
        onPauseOrDispose { viewModel.onScreenHidden() }
    }

    val currentOnClose by rememberUpdatedState(onClose)
    val currentOnHome by rememberUpdatedState(onHome)
    LaunchedEffect(viewModel, webView) {
        viewModel.onWebViewReady()
        viewModel.commands.collect { command ->
            if (command.targetsPage && webView.isRendererGone) return@collect
            when (command) {
                is BrowserCommand.Load -> webView.loadUrl(command.url)
                BrowserCommand.GoBack -> webView.goBack()
                BrowserCommand.GoForward -> webView.goForward()
                BrowserCommand.Reload -> webView.reload()
                BrowserCommand.Stop -> webView.stopLoading()
                BrowserCommand.ExitFullscreen -> fullscreen.exit()
                BrowserCommand.Close -> currentOnClose()
                BrowserCommand.GoHome -> currentOnHome()
                is BrowserCommand.ScrollPage -> webView.scrollOneScreen(command.direction)
                is BrowserCommand.Media -> webView.runMediaCommand(command.command)
            }
        }
    }

    // La décision revient au ViewModel ; la vue ne fournit que l'état d'historique de sa WebView.
    // Saisie ou historique affichés : c'est eux qui traitent Retour (leur BackHandler ferme la surcouche).
    BackHandler(enabled = layers.isBackHandledByBrowser) { viewModel.onBack(canGoBack = webView.canGoBack()) }

    val focus = rememberBrowserFocus(viewModel, webView, layers, pageState)
    val toolbarActions = remember(viewModel) {
        ToolbarActions(
            onBack = viewModel::goBack,
            onForward = viewModel::goForward,
            onReloadOrStop = viewModel::onReloadOrStop,
            onEditAddress = viewModel::openAddressInput,
            onToggleBookmark = viewModel::toggleBookmark,
            onMenu = viewModel::openMenu,
        )
    }

    val warningActions = remember(viewModel, webView) {
        SecurityWarningActions(
            onReturnToSafety = { viewModel.returnToSafety(canGoBack = webView.canGoBack()) },
            onToggleOptions = viewModel::toggleWarningOptions,
            onContinue = viewModel::continueDespiteWarning,
        )
    }

    val questionActions = remember(viewModel) {
        PageQuestionActions(
            onRefuse = viewModel::refusePageQuestion,
            onAllowMedia = viewModel::allowProtectedMedia,
            onSignIn = viewModel::signIn,
        )
    }

    val hudAlpha = rememberHudAlpha(isHidden = hud.isHidden)

    // Ordre d'empilement, du bas vers le haut : page (+ chargement / erreur) et barre d'outils, message
    // en bas d'écran, question de la page, menu, saisie d'adresse. La vidéo plein écran est hors de cette pile, au-dessus
    // de tout (montée dans le decorView par DecorFullscreenPresenter) ; seul le mode immersif suit son état ici.
    // `onFocusChanged` agrège l'état des premiers focusTarget en dessous : aucun `focusGroup()` ici, il ajouterait un
    // focusTarget conteneur que des `focusProperties` d'un parent pourraient rendre focalisable (cf. conventions, Retour).
    val focusManager = LocalFocusManager.current
    val rootModifier = modifier
        .fillMaxSize()
        .onFocusChanged { focus.hasFocus = it.hasFocus }
        // Page morte, pas encore remplacée (un cadre) : la touche est avalée, personne ne peut la recevoir.
        .onPreviewKeyEvent { event ->
            webView.isRendererGone ||
                viewModel.consumesKey(event, webView, pageKeys, moveFocusUp = { focusManager.moveFocus(FocusDirection.Up) })
        }
    Box(rootModifier) {
        BrowserContent(
            pageState = pageState,
            pageView = { PageView(webView, pageZoom, isVisible = pageState !is PageState.Error, isCovered = layers.isPageCovered) },
            onRetry = viewModel::retry,
            onHome = onHome,
            retryFocus = focus.retry,
            warningActions = warningActions,
            isWarningOptionsOpen = layers.isWarningOptionsOpen,
            hudAlpha = hudAlpha,
            toolbar = {
                if (hud.isToolbarShown) {
                    // Masquée par fondu (hudAlpha) mais toujours composée : le focus reste sur son élément.
                    BrowserToolbar(
                        state = toolbarState,
                        actions = toolbarActions,
                        isInteractive = hud.isToolbarInteractive,
                        addressFocus = focus.address,
                        menuFocus = focus.menuButton,
                    )
                }
            },
        )
        cursor(webView, hud.isCursorVisible, hud.isCursorShown)
        val shownNotice = notice
        val bottomMessage = when {
            shownNotice != null -> noticeText(shownNotice)
            hud.isInterfaceHelpShown -> stringResource(R.string.browser_interface_help)
            hud.isCursorHelpShown -> stringResource(R.string.browser_cursor_help)
            hud.isElementsHelpShown -> stringResource(R.string.browser_elements_help)
            else -> null
        }
        val bottomHint = if (shownNotice == null && (hud.isCursorHelpShown || hud.isElementsHelpShown)) {
            stringResource(R.string.browser_cursor_hold_up_hint)
        } else {
            null
        }
        bottomMessage?.let { BottomSnackbar(it, bottomHint, Modifier.hudFade(hudAlpha)) }
        layers.pageQuestion?.takeIf { layers.isPageQuestionShown }?.let { PageQuestionPanel(it, questionActions) }
        // Plein écran : les surcouches (leur Retour, leur piège à focus) laissent la main au lecteur, et reviennent après.
        val isMenuShown = layers.isMenuOpen && !layers.isFullscreen
        if (isMenuShown) menu()
        val isHistoryShown = layers.isHistoryOpen && !layers.isFullscreen
        if (isHistoryShown) history()
        val shownInput = layers.addressInput.takeUnless { layers.isFullscreen }
        shownInput?.let { addressInput(it) }
        if (fullscreen.view != null) ImmersiveMode()
    }
}

/** Place de l'ombre du message dans la bande du fondu : un calque à demi transparent rogne à ses bords. */
private val SnackbarShadowMargin = 16.dp

/** Message du bas. [modifier] (le fondu) ne couvre que sa bande : un calque plein écran coûterait 8 Mo à chaque image. */
@Composable
private fun BottomSnackbar(text: String, hint: String? = null, modifier: Modifier = Modifier) {
    OverscanSafeArea {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(
                modifier = Modifier
                    // Compense la marge du bas : le message reste posé sur le bord de la zone sûre.
                    .offset(y = SnackbarShadowMargin)
                    .then(modifier)
                    .fillMaxWidth()
                    .padding(vertical = SnackbarShadowMargin),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                hint?.let { KeyHintChip(it) }
                OpenCtvSnackbar(text = text)
            }
        }
    }
}

/** Astuce de touche (« Maintenir Haut : barre d'adresse ») au-dessus de la snackbar d'aide. */
@Composable
private fun KeyHintChip(label: String) {
    KeyHint(
        label = label,
        modifier = Modifier
            .background(OpenCtvColors.SurfaceContainerHigh, OpenCtvShapes.Full)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) { DPadIcon() }
}

/** Texte du message bref [notice] (les messages de zoom disent le niveau et l'hôte). */
@Composable
private fun noticeText(notice: BrowserNotice): String = when (notice) {
    BrowserNotice.BookmarkFailed -> stringResource(R.string.browser_notice_bookmark_failed)
    BrowserNotice.AdBlockFailed -> stringResource(R.string.browser_notice_adblock_failed)
    BrowserNotice.SettingFailed -> stringResource(R.string.browser_notice_setting_failed)
    is BrowserNotice.ContentRefused -> when (notice.content) {
        RefusedContent.File -> stringResource(R.string.browser_notice_file_refused)
        RefusedContent.Link -> stringResource(R.string.browser_notice_link_refused)
    }
    is BrowserNotice.AdPopupRefused -> stringResource(R.string.browser_notice_ad_popup_refused, notice.site)
    is BrowserNotice.AdBlockChanged -> {
        val change = if (notice.isEnabled) R.string.browser_notice_adblock_on else R.string.browser_notice_adblock_off
        val text = stringResource(change, notice.site)
        when (notice.refresh) {
            PageRefresh.None, PageRefresh.Requested -> text
            PageRefresh.Done -> stringResource(R.string.browser_notice_adblock_refreshed, text)
            PageRefresh.RefusedForForm -> stringResource(R.string.browser_notice_adblock_form_kept, text)
        }
    }
    BrowserNotice.FormNotResent -> stringResource(R.string.browser_notice_form_not_resent)
    BrowserNotice.InsecureHttpShown -> stringResource(R.string.security_notice_http_shown)
    BrowserNotice.UnverifiedCertificateShown -> stringResource(R.string.security_notice_certificate_shown)
    BrowserNotice.SecurityExceptionNotSaved -> stringResource(R.string.security_notice_not_saved)
    is BrowserNotice.ProtectedMediaRefused -> stringResource(R.string.browser_notice_protected_media_refused, notice.host)
    is BrowserNotice.NavigationModeChanged -> when (notice.mode) {
        NavigationMode.Elements -> stringResource(R.string.browser_notice_navigation_elements, notice.host)
        NavigationMode.Cursor -> stringResource(R.string.browser_notice_navigation_cursor, notice.host)
    }
    is BrowserNotice.ZoomSaved -> stringResource(R.string.browser_notice_zoom_saved, notice.zoom.percent, notice.host)
    is BrowserNotice.ZoomReset -> stringResource(R.string.browser_notice_zoom_reset, notice.zoom.percent, notice.host)
}
