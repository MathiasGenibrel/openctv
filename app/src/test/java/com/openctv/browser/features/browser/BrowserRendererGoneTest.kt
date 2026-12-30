package com.openctv.browser.features.browser

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.SecurityWarning
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.ui.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Mort du moteur de rendu (RAM insuffisante, plantage) : ce que voit l'utilisateur et quand la page revient. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserRendererGoneTest {

    private val url = "https://www.arte.tv/fr/"
    private val httpUrl = "http://192.168.1.10/"
    private val warning = SecurityWarning.InsecureHttp(httpUrl, "192.168.1.10")
    private val stopped = PageState.Error("arte.tv", LoadErrorCause.RendererGone)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** Page [url] affichée, avec un historique dans la WebView ; le chargement initial est déjà exécuté. */
    private suspend fun shownPage(): BrowserViewModel {
        val viewModel = BrowserViewModel(url, FakeBookmarks())
        viewModel.onScreenShown()
        viewModel.onWebViewReady()
        viewModel.commands.test { awaitItem() }
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = true, canGoForward = true)
        viewModel.onPageFinished(url)
        return viewModel
    }

    private fun TestScope.waitFor(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    private suspend fun BrowserViewModel.assertNothingSentToTheWebView() = commands.test { expectNoEvents() }

    private suspend fun BrowserViewModel.assertOnlyCommand(expected: BrowserCommand) = commands.test {
        assertThat(awaitItem()).isEqualTo(expected)
        expectNoEvents()
    }

    // --- Au premier plan

    @Test
    fun `Given a page on screen When its renderer dies Then the stopped page error shows and a new WebView is asked for`() = runTest {
        val viewModel = shownPage()

        viewModel.onRendererGone()

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        assertThat(viewModel.webViewGeneration.value).isEqualTo(1)
    }

    @Test
    fun `Given a page stopped on screen When the new WebView is ready Then nothing reloads until the user retries`() = runTest {
        val viewModel = shownPage()
        viewModel.onRendererGone()

        viewModel.onWebViewReady()

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        viewModel.assertNothingSentToTheWebView()

        viewModel.retry()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("arte.tv", 0f))
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given a page stopped on screen When the activity is recreated Then the page still waits for the user`() = runTest {
        val viewModel = shownPage()
        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        viewModel.onWebViewReady()

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        viewModel.assertNothingSentToTheWebView()
    }

    @Test
    fun `Given the user retries before the new WebView exists When it is ready Then it loads the page once`() = runTest {
        val viewModel = shownPage()
        viewModel.onRendererGone()

        viewModel.retry()
        viewModel.assertNothingSentToTheWebView()
        viewModel.onWebViewReady()

        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given a page too heavy for the TV When it dies again after a retry Then the error comes back without any reload`() = runTest {
        val viewModel = shownPage()
        viewModel.onRendererGone()
        viewModel.onWebViewReady()
        viewModel.retry()
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
        viewModel.onPageStarted(url)

        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        assertThat(viewModel.webViewGeneration.value).isEqualTo(2)
        viewModel.assertNothingSentToTheWebView()
    }

    @Test
    fun `Given a page with history When its renderer dies and the user presses Back Then the browser returns home`() = runTest {
        val viewModel = shownPage()
        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        viewModel.onBack(canGoBack = false)

        viewModel.assertOnlyCommand(BrowserCommand.Close)
    }

    @Test
    fun `Given a page with history When its renderer dies Then previous and next pages are no longer offered`() = runTest {
        val viewModel = shownPage()

        viewModel.onRendererGone()

        viewModel.toolbar.test {
            val toolbar = expectMostRecentItem()
            assertThat(toolbar.canGoBack).isFalse()
            assertThat(toolbar.canGoForward).isFalse()
        }
    }

    @Test
    fun `Given orders waiting for the page When its renderer dies Then only leaving the browser is still carried out`() = runTest {
        val viewModel = shownPage()
        viewModel.goBack()
        viewModel.onReloadOrStop()
        viewModel.goHome()

        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        viewModel.assertOnlyCommand(BrowserCommand.GoHome)
    }

    @Test
    fun `Given a video in fullscreen When the renderer dies and the player is removed Then Back leaves the error to home`() = runTest {
        val viewModel = shownPage()
        viewModel.onFullscreenShown()

        viewModel.onRendererGone()
        viewModel.onFullscreenHidden()
        viewModel.onWebViewReady()
        viewModel.onBack(canGoBack = false)

        assertThat(viewModel.layers.value.isFullscreen).isFalse()
        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        viewModel.assertOnlyCommand(BrowserCommand.Close)
    }

    @Test
    fun `Given a link waiting for its server When the renderer dies Then the error is about the page that was on screen`() = runTest {
        val viewModel = shownPage()
        viewModel.onNavigationRequested("https://slow.example/")
        viewModel.onProgressChanged(10)

        viewModel.onRendererGone()
        viewModel.onWebViewReady()
        viewModel.onBack(canGoBack = false)

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        assertThat(viewModel.pageUrl.value).isEqualTo(url)
        viewModel.assertOnlyCommand(BrowserCommand.Close)
    }

    // --- En arrière-plan

    @Test
    fun `Given the app in the background When Android reclaims the page Then it reloads by itself on return without any error`() = runTest {
        val viewModel = shownPage()
        viewModel.onScreenHidden()
        waitFor(60_000)

        viewModel.onRendererGone()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("arte.tv", 0f))
        viewModel.assertNothingSentToTheWebView()

        viewModel.onScreenShown()
        viewModel.onWebViewReady()

        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given the app frozen in the background When the loss is only reported just after the return Then the page reloads by itself`() = runTest {
        val viewModel = shownPage()
        viewModel.onScreenHidden()
        viewModel.onScreenShown()
        waitFor(500)

        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("arte.tv", 0f))
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given a page reloaded on return When it dies again under the user's eyes Then the error shows instead of a second reload`() = runTest {
        val viewModel = shownPage()
        viewModel.onScreenHidden()
        viewModel.onRendererGone()
        viewModel.onScreenShown()
        viewModel.onWebViewReady()
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
        viewModel.onPageStarted(url)

        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
        viewModel.assertNothingSentToTheWebView()
    }

    @Test
    fun `Given a system panel closed then opened again at once When Android reclaims the page later Then it reloads without any error`() = runTest {
        val viewModel = shownPage()
        viewModel.onScreenHidden()
        viewModel.onScreenShown()
        waitFor(500)
        viewModel.onScreenHidden()
        waitFor(60_000)

        viewModel.onRendererGone()
        viewModel.onScreenShown()
        viewModel.onWebViewReady()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("arte.tv", 0f))
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given the user back in the app for a while When the page dies Then the error shows`() = runTest {
        val viewModel = shownPage()
        viewModel.onScreenHidden()
        viewModel.onScreenShown()
        waitFor(BrowserViewModel.OFF_SCREEN_LOSS_GRACE.inWholeMilliseconds)

        viewModel.onRendererGone()

        assertThat(viewModel.pageState.value).isEqualTo(stopped)
    }

    // --- Sous un écran d'erreur ou d'avertissement (WebView invisible au premier plan)

    @Test
    fun `Given a security warning over a page When the renderer dies underneath Then the warning stays with its advanced options`() = runTest {
        val viewModel = shownPage()
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, warning))
        viewModel.toggleWarningOptions()

        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        assertThat((viewModel.pageState.value as PageState.Error).warning).isEqualTo(warning)
        assertThat(viewModel.layers.value.isWarningOptionsOpen).isTrue()
        assertThat(viewModel.webViewGeneration.value).isEqualTo(1)
        viewModel.assertNothingSentToTheWebView()
    }

    @Test
    fun `Given a page lost under a security warning When the user returns to safety Then that page is loaded again`() = runTest {
        val viewModel = shownPage()
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, warning))
        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        viewModel.returnToSafety(canGoBack = false)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("arte.tv", 0f))
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given a warning opened from a link When the activity is recreated and the user presses Back Then the page with the link is loaded again`() = runTest {
        val viewModel = shownPage()
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, warning))

        viewModel.onWebViewReady()
        assertThat((viewModel.pageState.value as PageState.Error).warning).isEqualTo(warning)
        viewModel.onBack(canGoBack = false)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("arte.tv", 0f))
        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }

    @Test
    fun `Given a warning on the very first page When the renderer dies and the user presses Back Then the browser returns home`() = runTest {
        val viewModel = BrowserViewModel(httpUrl, FakeBookmarks())
        viewModel.onWebViewReady()
        viewModel.onRendererGone()
        viewModel.onWebViewReady()

        viewModel.onBack(canGoBack = false)

        viewModel.assertOnlyCommand(BrowserCommand.Close)
    }

    @Test
    fun `Given a warning left in the background When Android reclaims the renderer Then the warning is still there on return`() = runTest {
        val viewModel = shownPage()
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, warning))
        viewModel.onScreenHidden()

        viewModel.onRendererGone()
        viewModel.onScreenShown()
        viewModel.onWebViewReady()

        assertThat((viewModel.pageState.value as PageState.Error).warning).isEqualTo(warning)
        viewModel.assertNothingSentToTheWebView()
    }

    @Test
    fun `Given a network error When the renderer dies underneath and the user retries Then the failed page is loaded again`() = runTest {
        val viewModel = shownPage()
        viewModel.onLoadError(WebLoadError(url, LoadErrorCause.Unreachable))
        viewModel.onRendererGone()
        viewModel.onWebViewReady()
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("arte.tv", LoadErrorCause.Unreachable))

        viewModel.retry()

        viewModel.assertOnlyCommand(BrowserCommand.Load(url))
    }
}
