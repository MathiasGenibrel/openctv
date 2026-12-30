package com.openctv.browser.features.browser

import androidx.lifecycle.ViewModelStore
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.SecurityWarning
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.features.browser.domain.BackAction
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.BrowserLayers
import com.openctv.browser.features.browser.domain.BrowserMode
import com.openctv.browser.features.browser.domain.LastPageRecorder
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.domain.backAction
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

/** Historique côté navigateur : ce qui est enregistré, la surcouche Historique et la réouverture d'une entrée. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserHistoryTest {

    private val url = "https://www.arte.tv/fr/"
    private val bookmarks = FakeBookmarks()
    private val visits = RecordingVisits()
    private val lastPages = mutableListOf<String>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(securityExceptions: FakeSecurityExceptions = FakeSecurityExceptions()) =
        BrowserViewModel(
            url, bookmarks, onPageVisited = { lastPages += it }, securityExceptions = securityExceptions, pageVisits = visits,
        )

    /** La page [url] est affichée et enregistrée, puis l'utilisateur efface tout l'historique par-dessus. */
    private fun clearedOverShownPage(): BrowserViewModel {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(url)
        viewModel.openHistory()
        viewModel.forgetOpenPage()
        visits.recorded.clear()
        lastPages.clear()
        return viewModel
    }

    @Test
    fun `Given a page finishes loading with its title When it is displayed Then it is recorded once with that title`() = runTest {
        val viewModel = viewModel()

        viewModel.onPageStarted(url)
        viewModel.onTitleChanged("ARTE")
        viewModel.onPageFinished(url)

        assertThat(visits.recorded).containsExactly(url to "ARTE")
    }

    @Test
    fun `Given a page finished before its title When the title arrives Then the visit is completed with the title`() = runTest {
        val viewModel = viewModel()

        viewModel.onPageStarted(url)
        viewModel.onPageFinished(url)
        viewModel.onTitleChanged("ARTE")

        assertThat(visits.recorded).containsExactly(url to "", url to "ARTE").inOrder()
    }

    @Test
    fun `Given a displayed page When it repeats the same title Then the visit is not written again`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onTitleChanged("ARTE")
        viewModel.onPageFinished(url)

        viewModel.onTitleChanged("ARTE")
        viewModel.onTitleChanged("(1) ARTE")
        viewModel.onTitleChanged("(1) ARTE")

        assertThat(visits.recorded).containsExactly(url to "ARTE", url to "(1) ARTE").inOrder()
    }

    @Test
    fun `Given a page whose loading screen is lifted by its commit or its progress When it has not finished Then nothing is recorded yet`() = runTest {
        val viewModel = viewModel()

        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onProgressChanged(90)

        assertThat((viewModel.pageState.value as PageState.Loading).isPageShown).isTrue()
        assertThat(visits.recorded).isEmpty()
    }

    @Test
    fun `Given a page still loading When its title arrives Then nothing is recorded before it is displayed`() = runTest {
        val viewModel = viewModel()

        viewModel.onPageStarted(url)
        viewModel.onTitleChanged("ARTE")

        assertThat(visits.recorded).isEmpty()
    }

    @Test
    fun `Given a single-page site already displayed When it changes its address without reloading Then the new address is recorded`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted("https://www.youtube.com/")
        viewModel.onUrlChanged("https://www.youtube.com/", canGoBack = false, canGoForward = false)
        viewModel.onTitleChanged("YouTube")
        viewModel.onPageFinished("https://www.youtube.com/")

        viewModel.onUrlChanged(video, canGoBack = true, canGoForward = false)
        viewModel.onTitleChanged("Une vidéo - YouTube")

        assertThat(visits.recorded).containsExactly(
            "https://www.youtube.com/" to "YouTube",
            video to "YouTube",
            video to "Une vidéo - YouTube",
        ).inOrder()
    }

    // --- « Reprendre la dernière page » sur un site monopage

    private val home = "https://www.youtube.com/"
    private val video = "https://www.youtube.com/watch?v=abc"

    /** Accueil de YouTube affiché et mémorisé comme dernière page. */
    private fun singlePageSite(): BrowserViewModel {
        val viewModel = viewModel()
        viewModel.onPageStarted(home)
        viewModel.onUrlChanged(home, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(home)
        lastPages.clear()
        return viewModel
    }

    private fun TestScope.waitForAddressToSettle() {
        advanceTimeBy(LastPageRecorder.SETTLE_DELAY)
        runCurrent()
    }

    @Test
    fun `Given a single-page site When the user opens a video without any reload Then this video is the last page`() = runTest {
        val viewModel = singlePageSite()

        viewModel.onUrlChanged(video, canGoBack = true, canGoForward = false)
        waitForAddressToSettle()

        assertThat(lastPages).containsExactly(video)
    }

    @Test
    fun `Given a search that rewrites the address at each character When the user types Then the last page is written once`() = runTest {
        val viewModel = singlePageSite()

        listOf("a", "ar", "art", "arte").forEach { typed ->
            viewModel.onUrlChanged("${home}results?q=$typed", canGoBack = true, canGoForward = false)
            advanceTimeBy(500)
        }
        assertThat(lastPages).isEmpty()
        waitForAddressToSettle()

        assertThat(lastPages).containsExactly("${home}results?q=arte")
    }

    @Test
    fun `Given a video just opened on a single-page site When the user leaves the app at once Then it is still the last page`() = runTest {
        val viewModel = singlePageSite()
        viewModel.onUrlChanged(video, canGoBack = true, canGoForward = false)

        viewModel.onScreenHidden()
        waitForAddressToSettle()

        assertThat(lastPages).containsExactly(video)
    }

    @Test
    fun `Given a video just opened on a single-page site When the user leaves the browser at once Then it is still the last page`() = runTest {
        val viewModel = singlePageSite()
        val screen = ViewModelStore().apply { put("browser", viewModel) }
        viewModel.onUrlChanged(video, canGoBack = true, canGoForward = false)

        screen.clear()

        assertThat(lastPages).containsExactly(video)
    }

    @Test
    fun `Given a video just opened When the whole history is cleared Then the last page stays forgotten`() = runTest {
        val viewModel = singlePageSite()
        viewModel.onUrlChanged(video, canGoBack = true, canGoForward = false)

        viewModel.forgetOpenPage()
        viewModel.onUrlChanged(video, canGoBack = true, canGoForward = false)
        waitForAddressToSettle()
        viewModel.onScreenHidden()

        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given a page forgotten while it was loading When it sets its own address again Then it stays forgotten`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.forgetOpenPage()
        viewModel.onPageFinished(url)

        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        waitForAddressToSettle()

        assertThat(visits.recorded).isEmpty()
        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given a page still loading When its address is committed Then it is recorded only once it is displayed`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)

        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)

        assertThat(visits.recorded).containsExactly(url to "")
    }

    @Test
    fun `Given a security warning is shown When the engine reports an address change Then nothing is recorded`() = runTest {
        val viewModel = BrowserViewModel("http://nas.maison/", bookmarks, pageVisits = visits)
        viewModel.onWebViewReady()

        viewModel.onUrlChanged("http://nas.maison/", canGoBack = false, canGoForward = false)

        assertThat(visits.recorded).isEmpty()
    }

    @Test
    fun `Given a load error When WebView finishes its own error page Then nothing is recorded`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)

        viewModel.onLoadError(WebLoadError(url, LoadErrorCause.Unreachable))
        viewModel.onPageFinished("data:text/html,error")
        viewModel.onTitleChanged("Webpage not available")

        assertThat(visits.recorded).isEmpty()
    }

    @Test
    fun `Given an HTTP page without exception When the user goes back to safety Then the warning is never recorded`() = runTest {
        val viewModel = BrowserViewModel("http://nas.maison/", bookmarks, pageVisits = visits)
        viewModel.onWebViewReady()
        assertThat((viewModel.pageState.value as PageState.Error).warning).isInstanceOf(SecurityWarning.InsecureHttp::class.java)

        viewModel.onPageFinished("http://nas.maison/")
        viewModel.returnToSafety(canGoBack = false)

        assertThat(visits.recorded).isEmpty()
    }

    @Test
    fun `Given a security warning is shown When the engine finishes the page under it Then the warning page is not recorded`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onLoadError(WebLoadError("https://self-signed.example/", LoadErrorCause.Unknown))

        viewModel.onPageFinished("https://self-signed.example/")

        assertThat(visits.recorded).isEmpty()
    }

    @Test
    fun `Given a page still loading When it finishes under a warning and the user returns to it Then it is recorded`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onTitleChanged("Arte")
        viewModel.onAddressChosen("http://nas.maison/")

        viewModel.onPageFinished(url)
        viewModel.returnToSafety(canGoBack = false)

        assertThat(visits.recorded).containsExactly(url to "Arte")
        assertThat(lastPages).containsExactly(url)
    }

    @Test
    fun `Given a page that failed after its address was committed When the engine finishes it Then nothing is recorded`() = runTest {
        val viewModel = viewModel()
        viewModel.onLoadError(WebLoadError(url, LoadErrorCause.Unreachable))
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)

        viewModel.onPageFinished(url)

        assertThat(visits.recorded).isEmpty()
        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given an old entry that holds a password When it is opened again Then the password is neither shown nor written`() = runTest {
        val viewModel = BrowserViewModel(
            "https://admin:secret@nas.maison/", bookmarks, onPageVisited = { lastPages += it }, pageVisits = visits,
        )
        viewModel.onWebViewReady()
        viewModel.commands.test { assertThat(awaitItem()).isEqualTo(BrowserCommand.Load("https://nas.maison/")) }
        viewModel.onHistoryEntryChosen("https://admin:secret@nas.maison/films/")

        assertThat(viewModel.pageUrl.value).isEqualTo("https://nas.maison/films/")
        viewModel.commands.test { assertThat(awaitItem()).isEqualTo(BrowserCommand.Load("https://nas.maison/films/")) }
    }

    @Test
    fun `Given the menu is open When the user opens the history Then the menu closes and the history is the top layer`() = runTest {
        val viewModel = viewModel()
        viewModel.enterInterfaceMode()
        viewModel.openMenu()

        viewModel.openHistory()

        val layers = viewModel.layers.value
        assertThat(layers.isHistoryOpen).isTrue()
        assertThat(layers.isMenuOpen).isFalse()
        assertThat(layers.backAction(canGoBack = true)).isEqualTo(BackAction.CloseHistory)
    }

    @Test
    fun `Given the history is open When Back is pressed Then it closes and the page is untouched`() = runTest {
        val viewModel = viewModel()
        viewModel.onWebViewReady()
        viewModel.openHistory()

        viewModel.onBack(canGoBack = true)

        assertThat(viewModel.layers.value.isHistoryOpen).isFalse()
        viewModel.commands.test {
            assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(url))
            expectNoEvents()
        }
    }

    @Test
    fun `Given the history was cleared over an open page When the page changes its title or finishes again Then it is not recorded again`() = runTest {
        val viewModel = clearedOverShownPage()

        viewModel.onTitleChanged("(1) ARTE")
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(url)
        viewModel.closeHistory()
        viewModel.onTitleChanged("(2) ARTE")

        assertThat(visits.recorded).isEmpty()
        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given the history was cleared over a page still loading When the page finishes Then it is not recorded`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.openHistory()
        viewModel.forgetOpenPage()

        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onTitleChanged("ARTE")
        viewModel.onPageFinished(url)

        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loaded::class.java)
        assertThat(visits.recorded).isEmpty()
        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given the history was cleared over an open page When the user reloads it or follows a link Then the visit is recorded`() = runTest {
        val viewModel = clearedOverShownPage()
        val next = "https://france.tv/"

        viewModel.onPageStarted(url)
        viewModel.onPageFinished(url)
        viewModel.onPageStarted(next)
        viewModel.onPageFinished(next)

        assertThat(visits.recorded).containsExactly(url to "", next to "").inOrder()
        assertThat(lastPages).containsExactly(url, next).inOrder()
    }

    @Test
    fun `Given the history was cleared over a single-page site When the user opens another of its pages Then that page is recorded`() = runTest {
        val viewModel = clearedOverShownPage()

        viewModel.onUrlChanged("${url}videos/", canGoBack = true, canGoForward = false)

        assertThat(visits.recorded).containsExactly("${url}videos/" to "")
    }

    @Test
    fun `Given a video in fullscreen When the history is requested Then it stays closed`() = runTest {
        val viewModel = viewModel()
        viewModel.onFullscreenShown()

        viewModel.openHistory()

        assertThat(viewModel.layers.value.isHistoryOpen).isFalse()
    }

    @Test
    fun `Given the history is open When the user picks an https page Then it loads in the browser and the history closes`() = runTest {
        val viewModel = viewModel()
        viewModel.enterInterfaceMode()
        viewModel.openHistory()

        viewModel.onHistoryEntryChosen("https://france.tv/")

        assertThat(viewModel.layers.value.isHistoryOpen).isFalse()
        assertThat(viewModel.layers.value.mode).isEqualTo(BrowserMode.Page)
        viewModel.commands.test { assertThat(awaitItem()).isEqualTo(BrowserCommand.Load("https://france.tv/")) }
    }

    @Test
    fun `Given the history is open When the user picks an HTTP page without exception Then the warning shows instead of the page`() = runTest {
        val viewModel = viewModel()
        viewModel.openHistory()

        viewModel.onHistoryEntryChosen("http://nas.maison/")

        val state = viewModel.pageState.value as PageState.Error
        assertThat(state.warning).isInstanceOf(SecurityWarning.InsecureHttp::class.java)
        viewModel.commands.test { expectNoEvents() }
    }

    @Test
    fun `Given the history above every other layer When Back is pressed Then the history closes first`() {
        val layers = BrowserLayers(isMenuOpen = true, mode = BrowserMode.Interface, isHistoryOpen = true)

        assertThat(layers.backAction(canGoBack = true)).isEqualTo(BackAction.CloseHistory)
        assertThat(layers.isOverlayOpen).isTrue()
    }
}

private class RecordingVisits : PageVisitsContract {
    val recorded = mutableListOf<Pair<String, String>>()

    override suspend fun recordVisit(url: String, title: String): Resource<Unit> {
        recorded += url to title
        return Resource.Success(Unit)
    }
}
