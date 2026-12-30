package com.openctv.browser.features.browser

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.RefusedContent
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.ui.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Fichier (PDF, archive) ou lien vers une autre application : jamais d'écran vide ni de chargement sans fin. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserRefusedContentTest {
    private val page = "https://www.arte.tv/fr/"
    private val pdf = "https://resto.example/menu.pdf"

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun openedOn(url: String) = BrowserViewModel(url, FakeBookmarks()).apply { onWebViewReady() }

    private fun BrowserViewModel.showPage(url: String) {
        onPageStarted(url)
        onUrlChanged(url, canGoBack = false, canGoForward = false)
        onPageFinished(url)
    }

    @Test
    fun `Given a page on screen When the user clicks a link to a file Then the page stays and a message explains`() {
        val viewModel = openedOn(page).apply { showPage(page) }

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(viewModel.pageUrl.value).isEqualTo(page)
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.ContentRefused(RefusedContent.File))
    }

    @Test
    fun `Given a page on screen When the user types the address of a file Then the page and its address come back with a message`() {
        val viewModel = openedOn(page).apply { showPage(page) }
        viewModel.onAddressChosen(pdf)
        // Le moteur termine sa progression sans qu'aucune page n'ait commencé.
        viewModel.onProgressChanged(100)

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(viewModel.pageUrl.value).isEqualTo(page)
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.ContentRefused(RefusedContent.File))
    }

    @Test
    fun `Given the start page is a file When it opens Then an error screen replaces the loading and Back leaves the browser`() = runTest {
        val viewModel = openedOn(pdf)

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("resto.example", LoadErrorCause.FileNotSupported))
        viewModel.commands.test {
            assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(pdf))
            viewModel.onBack(canGoBack = false)
            assertThat(awaitItem()).isEqualTo(BrowserCommand.Close)
        }
    }

    @Test
    fun `Given the start page is a file When the engine stops loading before saying why Then the error still says it is a file`() {
        val viewModel = openedOn(pdf)
        viewModel.onProgressChanged(100)

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("resto.example", LoadErrorCause.FileNotSupported))
    }

    @Test
    fun `Given the file could not be reached When the user retries and it answers Then the error says it is a file`() {
        val viewModel = openedOn(pdf)
        viewModel.onPageStarted(pdf)
        viewModel.onLoadError(WebLoadError(pdf, LoadErrorCause.Unreachable))
        // Le moteur a validé sa propre page d'erreur à cette adresse : ce n'est pas une page à laquelle revenir.
        viewModel.onUrlChanged(pdf, canGoBack = false, canGoForward = false)
        viewModel.retry()

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("resto.example", LoadErrorCause.FileNotSupported))
    }

    @Test
    fun `Given an http warning over a page When the user types the address of a file Then the page under the warning comes back`() {
        val viewModel = openedOn(page).apply { showPage(page) }
        viewModel.onAddressChosen("http://192.168.1.10/")
        viewModel.onAddressChosen(pdf)

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(viewModel.pageUrl.value).isEqualTo(page)
    }

    @Test
    fun `Given a typed address that redirects to another app When it is refused Then an error screen explains it without any click`() {
        val viewModel = openedOn("https://maps.example/")

        viewModel.onContentRefused(RefusedContent.Link, hasGesture = false)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("maps.example", LoadErrorCause.LinkNotSupported))
    }

    @Test
    fun `Given a page on screen When it tries to open an app by itself Then nothing is shown`() {
        val viewModel = openedOn(page).apply { showPage(page) }

        viewModel.onContentRefused(RefusedContent.Link, hasGesture = false)

        assertThat(viewModel.notice.value).isNull()
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
    }

    @Test
    fun `Given a page still loading When the user clicks a link to a file Then the page keeps loading under the message`() {
        val viewModel = openedOn(page)
        viewModel.onPageStarted(page)
        viewModel.onUrlChanged(page, canGoBack = false, canGoForward = false)
        val loading = viewModel.pageState.value

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(loading)
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.ContentRefused(RefusedContent.File))
    }

    @Test
    fun `Given a warning on screen When the page under it offers a file Then the warning stays`() {
        val viewModel = openedOn(page).apply { showPage(page) }
        viewModel.onAddressChosen("http://192.168.1.10/")
        val warning = viewModel.pageState.value

        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(warning)
        assertThat(viewModel.notice.value).isNull()
    }

    @Test
    fun `Given a retry stopped then Back to the page before When that page meets a file or an app link Then it stays on screen`() {
        val viewModel = openedOn(page).apply { showPage(page) }
        viewModel.onNavigationRequested("https://resto.example/", isRedirect = false, hasGesture = true)
        viewModel.onLoadError(WebLoadError("https://resto.example/", LoadErrorCause.Unreachable))
        viewModel.onUrlChanged("https://resto.example/", canGoBack = true, canGoForward = false)
        viewModel.retry()
        viewModel.onReloadOrStop()
        viewModel.onBack(canGoBack = true)
        viewModel.showPage(page)

        viewModel.onContentRefused(RefusedContent.Link, hasGesture = false)
        assertThat(viewModel.notice.value).isNull()
        viewModel.onContentRefused(RefusedContent.File, hasGesture = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.ContentRefused(RefusedContent.File))
    }
}
