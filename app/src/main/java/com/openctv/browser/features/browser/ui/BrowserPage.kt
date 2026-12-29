package com.openctv.browser.features.browser.ui

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.ExpressiveShape
import com.openctv.browser.core.designsystem.OpenCtvButton
import com.openctv.browser.core.designsystem.OpenCtvButtonStyle
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvTheme
import com.openctv.browser.core.designsystem.OverscanSafeArea
import com.openctv.browser.core.designsystem.asShape
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.PointerAwareWebView
import com.openctv.browser.core.webview.pageZoomLayout
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.domain.isVeiled

/*
 * La page et ce qui la remplace (chargement plein écran, erreur), avec la barre d'outils et la progression
 * au-dessus. Ni ViewModel ni WebView ici hors [PageView] / [WebViewLifecycle] : [BrowserContent] est
 * prévisualisable.
 */

/**
 * @param isCovered une surcouche opaque cache la page : elle n'est plus dessinée (une vidéo ou une animation CSS coûtait
 * sinon autant que visible), mais reste `visible` pour le moteur. Jamais `View.INVISIBLE` ici : la page passerait en
 * `hidden` et YouTube se mettrait en pause (cf. [DecorFullscreenPresenter]).
 */
@Composable
internal fun PageView(webView: PointerAwareWebView, zoom: PageZoom, isVisible: Boolean, isCovered: Boolean) {
    // AndroidView ne rejoue pas sa fabrique : sans cette clé, une WebView remplacée resterait à l'écran.
    key(webView) {
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize().drawWithContent { if (!isCovered) drawContent() }.pageZoomLayout(zoom),
            update = {
                // Invisible = non focalisable : l'écran d'erreur garde le focus.
                it.visibility = if (isVisible) View.VISIBLE else View.INVISIBLE
                // Une seule WebView : le zoom la remet en page, sans recharger la page (historique et état conservés).
                webView.applyPageZoom(zoom)
            },
        )
    }
}

/**
 * Pause / reprise de [webView] avec l'écran, puis libération quand elle quitte la composition (sortie du
 * navigateur, recréation de l'activité, WebView remplacée) : le plein écran vidéo est d'abord rendu à la page
 * ([fullscreen]), jamais à une WebView déjà détruite. Moteur de rendu mort : il est seulement démonté.
 */
@Composable
internal fun WebViewLifecycle(webView: PointerAwareWebView, fullscreen: BrowserFullscreen) {
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView, fullscreen) {
        val observer = LifecycleEventObserver { _, event -> webView.follow(event) }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // Quittée hors écran : la prochaine WebView naîtrait avec ses minuteurs suspendus.
            webView.onAppShown()
            if (webView.isRendererGone) fullscreen.onHide() else fullscreen.exit()
            webView.destroy()
        }
    }
}

/**
 * Ce que la page fait quand l'app change d'état : en pause (panneau du système par-dessus), elle ne se dessine plus ; plus
 * affichée du tout, elle se tait et s'arrête ([PointerAwareWebView.onAppHidden]).
 */
internal fun PointerAwareWebView.follow(event: Lifecycle.Event) {
    when (event) {
        Lifecycle.Event.ON_START -> onAppShown()
        Lifecycle.Event.ON_STOP -> onAppHidden()
        // Morte en arrière-plan, elle n'est remplacée qu'après la reprise : elle ne doit pas être réveillée.
        Lifecycle.Event.ON_PAUSE -> if (!isRendererGone) onPause()
        Lifecycle.Event.ON_RESUME -> if (!isRendererGone) onResume()
        else -> Unit
    }
}

/** Partie sans WebView ni ViewModel : prévisualisable. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BrowserContent(
    pageState: PageState,
    pageView: @Composable () -> Unit,
    onRetry: () -> Unit,
    onHome: () -> Unit,
    modifier: Modifier = Modifier,
    retryFocus: FocusRequester = remember { FocusRequester() },
    toolbar: @Composable () -> Unit = {},
    warningActions: SecurityWarningActions? = null,
    isWarningOptionsOpen: Boolean = false,
    /** Fondu de la barre d'outils et de la progression, masquées ensemble ([rememberHudAlpha]). */
    hudAlpha: State<Float> = remember { mutableFloatStateOf(1f) },
) {
    Box(modifier = modifier.fillMaxSize().background(OpenCtvColors.Surface)) {
        pageView()
        when (pageState) {
            is PageState.Loading -> if (pageState.isVeiled) LoadingContent(pageState.site)
            is PageState.Error -> {
                val warning = pageState.warning
                if (warning != null && warningActions != null) {
                    // « Retour en sécurité » reprend le focus initial de l'écran d'erreur (retryFocus).
                    SecurityWarningContent(warning, isWarningOptionsOpen, warningActions, primaryFocus = retryFocus)
                } else {
                    ErrorContent(pageState, onRetry, onHome, retryFocus)
                }
            }
            is PageState.Loaded -> Unit
        }
        OverscanSafeArea {
            Column(Modifier.hudFade(hudAlpha).fillMaxWidth()) {
                toolbar()
                if (pageState is PageState.Loading) {
                    LinearWavyProgressIndicator(
                        progress = { pageState.progress },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        // Vague immobile : animée, elle redessinerait l'écran à chaque image tant que la page charge.
                        waveSpeed = 0.dp,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun LoadingContent(site: String) {
    Box(Modifier.fillMaxSize().background(OpenCtvColors.Surface), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            ContainedLoadingIndicator(modifier = Modifier.size(96.dp))
            Spacer(Modifier.height(24.dp))
            Text(
                text = stringResource(R.string.browser_loading, site),
                style = MaterialTheme.typography.titleMedium,
                color = OpenCtvColors.OnSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ErrorContent(state: PageState.Error, onRetry: () -> Unit, onHome: () -> Unit, retryFocus: FocusRequester) {
    // Sans « Réessayer », c'est « Accueil » qui porte le focus de l'écran.
    val isRetryShown = state.cause.isRetryUseful
    LaunchedEffect(isRetryShown) { retryFocus.requestFocus() }

    Box(Modifier.fillMaxSize().background(OpenCtvColors.Surface), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(48.dp)) {
            Box(
                modifier = Modifier
                    .size(112.dp)
                    .background(OpenCtvColors.ErrorContainer, ExpressiveShape.Cookie12.asShape()),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "!",
                    style = MaterialTheme.typography.displaySmall,
                    color = OpenCtvColors.OnErrorContainer,
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = errorTitle(state),
                style = MaterialTheme.typography.headlineMedium,
                color = OpenCtvColors.OnSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(errorMessageRes(state.cause)),
                style = MaterialTheme.typography.bodyLarge,
                color = OpenCtvColors.OnSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(32.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                if (isRetryShown) {
                    OpenCtvButton(onClick = onRetry, modifier = Modifier.focusRequester(retryFocus)) {
                        Text(stringResource(R.string.browser_error_retry))
                    }
                }
                OpenCtvButton(
                    onClick = onHome,
                    modifier = if (isRetryShown) Modifier else Modifier.focusRequester(retryFocus),
                    style = if (isRetryShown) OpenCtvButtonStyle.Tonal else OpenCtvButtonStyle.Filled,
                ) {
                    Text(stringResource(R.string.browser_error_home))
                }
            }
        }
    }
}

/** Réessayer un fichier ou un lien vers une autre application donnerait toujours le même refus. */
private val LoadErrorCause.isRetryUseful: Boolean
    get() = this != LoadErrorCause.FileNotSupported && this != LoadErrorCause.LinkNotSupported

/** « Impossible d'atteindre » serait faux pour une page arrêtée alors qu'elle était affichée, un fichier, ou un mot de passe non donné. */
@Composable
private fun errorTitle(state: PageState.Error): String = when (state.cause) {
    LoadErrorCause.RendererGone -> stringResource(R.string.browser_error_stopped_title)
    LoadErrorCause.FileNotSupported -> stringResource(R.string.browser_error_file_title)
    LoadErrorCause.LinkNotSupported -> stringResource(R.string.browser_error_link_title)
    LoadErrorCause.PasswordRequired -> stringResource(R.string.browser_error_password_title)
    else -> stringResource(R.string.browser_error_title, state.site)
}

private fun errorMessageRes(cause: LoadErrorCause): Int = when (cause) {
    LoadErrorCause.Unreachable -> R.string.browser_error_unreachable
    LoadErrorCause.InvalidCertificate -> R.string.browser_error_certificate
    LoadErrorCause.Unknown -> R.string.browser_error_unknown
    LoadErrorCause.RendererGone -> R.string.browser_error_stopped
    LoadErrorCause.FileNotSupported -> R.string.browser_error_file
    LoadErrorCause.LinkNotSupported -> R.string.browser_error_link
    LoadErrorCause.PasswordRequired -> R.string.browser_error_password
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun BrowserLoadingPreview() {
    OpenCtvTheme {
        BrowserContent(PageState.Loading("arte.tv", 0.4f), pageView = {}, onRetry = {}, onHome = {})
    }
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun BrowserErrorPreview() {
    OpenCtvTheme {
        BrowserContent(
            PageState.Error("arte.tv", LoadErrorCause.Unreachable), pageView = {}, onRetry = {}, onHome = {},
        )
    }
}
