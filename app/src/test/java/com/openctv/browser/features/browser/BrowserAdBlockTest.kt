package com.openctv.browser.features.browser

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.ui.BrowserCommand
import com.openctv.browser.features.browser.ui.BrowserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Bloqueur vu depuis la page : le choix du menu s'applique tout de suite, un pop-up refusé ne dérange pas la page. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserAdBlockTest {
    private val page = "https://www.arte.tv/fr/"
    private val adPopup = "https://www.popads.example/land?id=1"
    private val saved = Resource.Success(Unit)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun pageOnScreen() = BrowserViewModel(page, FakeBookmarks()).apply {
        onWebViewReady()
        onPageStarted(page)
        onUrlChanged(page, canGoBack = false, canGoForward = false)
        onPageFinished(page)
    }

    @Test
    fun `Given a page broken by the blocker When the user turns it off for the site Then the menu closes, the page reloads and a message says so`() =
        runTest {
            val viewModel = pageOnScreen()
            viewModel.openMenu()

            viewModel.commands.test {
                assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(page))
                viewModel.onAdBlockToggled(isEnabled = false, saved)
                assertThat(awaitItem()).isEqualTo(BrowserCommand.Reload)
            }
            assertThat(viewModel.layers.value.isMenuOpen).isFalse()
            assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.AdBlockChanged(isEnabled = false, "arte.tv"))
        }

    @Test
    fun `Given the choice could not be saved When the menu reports it Then the page is not reloaded and a brief message explains it`() =
        runTest {
            val viewModel = pageOnScreen()
            viewModel.openMenu()

            viewModel.commands.test {
                assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(page))
                viewModel.onAdBlockToggled(isEnabled = false, Resource.Error("disk"))
                expectNoEvents()
            }
            assertThat(viewModel.layers.value.isMenuOpen).isTrue()
            assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.AdBlockFailed)
            advanceTimeBy(BrowserViewModel.NOTICE_DURATION)
            runCurrent()
            assertThat(viewModel.notice.value).isNull()
        }

    @Test
    fun `Given a typed address still awaited When the user turns the blocker off for it Then the page behind is not reloaded in its place`() =
        runTest {
            val viewModel = pageOnScreen()
            viewModel.onAddressChosen("https://france.tv/")

            viewModel.commands.test {
                assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(page))
                assertThat(awaitItem()).isEqualTo(BrowserCommand.Load("https://france.tv/"))
                viewModel.onAdBlockToggled(isEnabled = false, saved)
                expectNoEvents()
            }
            assertThat(viewModel.pageUrl.value).isEqualTo("https://france.tv/")
        }

    @Test
    fun `Given a page that failed to load When the user turns the blocker off for it Then its address is tried again`() = runTest {
        val viewModel = pageOnScreen()
        viewModel.onLoadError(WebLoadError(page, LoadErrorCause.Unreachable))

        viewModel.commands.test {
            assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(page))
            viewModel.onAdBlockToggled(isEnabled = true, saved)
            assertThat(awaitItem()).isEqualTo(BrowserCommand.Load(page))
        }
    }

    @Test
    fun `Given a page on screen When an ad popup is refused Then the page stays and a brief message names the ad site`() {
        val viewModel = pageOnScreen()

        viewModel.onAdPopupRefused(adPopup)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(viewModel.pageUrl.value).isEqualTo(page)
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.AdPopupRefused("popads.example"))
    }

    @Test
    fun `Given a clicked link on its way When the same click also opens an ad popup Then the link still opens`() {
        val viewModel = pageOnScreen()
        viewModel.onNavigationRequested("https://www.arte.tv/fr/videos/")

        viewModel.onAdPopupRefused(adPopup)
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)

        viewModel.onPageStarted("https://www.arte.tv/fr/videos/")
        assertThat(viewModel.pageUrl.value).isEqualTo("https://www.arte.tv/fr/videos/")
    }

    @Test
    fun `Given a security warning on screen When the page behind opens an ad popup Then the warning stays alone`() {
        val viewModel = pageOnScreen()
        viewModel.onAddressChosen("http://192.168.1.10/")
        val warning = viewModel.pageState.value

        viewModel.onAdPopupRefused(adPopup)

        assertThat(viewModel.pageState.value).isEqualTo(warning)
        assertThat(viewModel.notice.value).isNull()
    }
}
