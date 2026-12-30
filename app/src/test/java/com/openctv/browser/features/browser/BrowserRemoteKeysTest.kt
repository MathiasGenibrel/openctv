package com.openctv.browser.features.browser

import android.view.KeyEvent
import android.webkit.WebView
import androidx.compose.ui.input.key.KeyEvent as ComposeKeyEvent
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.remote.RemoteAction
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.MediaCommand
import com.openctv.browser.core.webview.SecurityWarning
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.core.webview.ScrollDirection
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.PadKey
import com.openctv.browser.features.browser.ui.BrowserViewModel
import com.openctv.browser.features.browser.ui.FullscreenKeys
import com.openctv.browser.features.browser.ui.PageKeyHandler
import com.openctv.browser.features.browser.ui.consumesKey
import com.openctv.browser.features.search.domain.SearchMode
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Touches « confort » de la télécommande : routage selon la page, les surcouches et le plein écran. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserRemoteKeysTest {

    private val url = "https://www.arte.tv/fr/"
    private val bookmarks = FakeBookmarks()
    private val scrollDown = RemoteAction.ScrollPage(ScrollDirection.Down)
    private val togglePlayback = RemoteAction.Media(MediaCommand.TogglePlayback)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = BrowserViewModel(url, bookmarks).also { drainInitialLoad(it) }

    private fun drainInitialLoad(viewModel: BrowserViewModel) = viewModel.onWebViewReady()

    @Test
    fun `Given a page shown When Channel Down is pressed Then the page is asked to scroll down one screen`() = runTest {
        val viewModel = viewModel()
        viewModel.commands.test {
            skipItems(1) // chargement initial
            val isConsumed = viewModel.onRemoteAction(scrollDown, isRepeat = false)

            assertThat(isConsumed).isTrue()
            assertThat(awaitItem()).isEqualTo(BrowserCommand.ScrollPage(ScrollDirection.Down))
        }
    }

    @Test
    fun `Given a security warning dismissed while the engine still reports an editor When Search is pressed Then the address input opens`() = runTest {
        val httpUrl = "http://neverssl.com/"
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(url)
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, SecurityWarning.InsecureHttp(httpUrl, "neverssl.com")))
        viewModel.onBack(canGoBack = true)

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenSearch, isRepeat = false, isPageTextFieldFocused = true)

        assertThat(isConsumed).isTrue()
        assertThat(viewModel.layers.value.addressInput?.mode).isEqualTo(SearchMode.Browse)
    }

    @Test
    fun `Given a warning dismissed When the user clicks a field of the page Then digits go to that field again`() = runTest {
        val httpUrl = "http://neverssl.com/"
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(url)
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, SecurityWarning.InsecureHttp(httpUrl, "neverssl.com")))
        viewModel.onBack(canGoBack = true)
        viewModel.onCursorKeyConsumed(PadKey.Ok)

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenFavorite(1), isRepeat = false, isPageTextFieldFocused = true)

        assertThat(isConsumed).isFalse()
    }

    @Test
    fun `Given a warning dismissed When the user only moves the pointer Then Search still opens the address input`() = runTest {
        val viewModel = viewModel()
        dismissHttpWarning(viewModel)
        viewModel.onCursorKeyConsumed(PadKey.Right)

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenSearch, isRepeat = false, isPageTextFieldFocused = true)

        assertThat(isConsumed).isTrue()
        assertThat(viewModel.layers.value.addressInput?.mode).isEqualTo(SearchMode.Browse)
    }

    @Test
    fun `Given a warning dismissed When a new page starts loading Then a focused field of that page gets the digits`() = runTest {
        val viewModel = viewModel()
        dismissHttpWarning(viewModel)
        viewModel.onPageStarted("https://duckduckgo.com/")

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenFavorite(1), isRepeat = false, isPageTextFieldFocused = true)

        assertThat(isConsumed).isFalse()
    }

    /** example.org affiché, avertissement HTTP refusé, puis Retour : la page d'avant est de nouveau à l'écran. */
    private fun dismissHttpWarning(viewModel: BrowserViewModel) {
        val httpUrl = "http://neverssl.com/"
        viewModel.onPageStarted(url)
        viewModel.onUrlChanged(url, canGoBack = false, canGoForward = false)
        viewModel.onPageFinished(url)
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, SecurityWarning.InsecureHttp(httpUrl, "neverssl.com")))
        viewModel.onBack(canGoBack = true)
    }

    @Test
    fun `Given a page shown with a text field focused When a digit is pressed Then it is left to the field`() = runTest {
        val viewModel = viewModel()
        viewModel.onPageStarted(url)
        viewModel.onPageFinished(url)

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenFavorite(1), isRepeat = false, isPageTextFieldFocused = true)

        assertThat(isConsumed).isFalse()
    }

    @Test
    fun `Given a video in the page outside fullscreen When Play-Pause is pressed Then the video command is sent`() = runTest {
        val viewModel = viewModel()
        viewModel.commands.test {
            skipItems(1)
            viewModel.onRemoteAction(togglePlayback, isRepeat = false)

            assertThat(awaitItem()).isEqualTo(BrowserCommand.Media(MediaCommand.TogglePlayback))
        }
    }

    @Test
    fun `Given Play-Pause held down When it repeats Then the video is not toggled again`() = runTest {
        val viewModel = viewModel()
        viewModel.commands.test {
            skipItems(1)
            val isConsumed = viewModel.onRemoteAction(togglePlayback, isRepeat = true)

            assertThat(isConsumed).isTrue()
            expectNoEvents()
        }
    }

    @Test
    fun `Given the menu open When a page key is pressed Then it is not consumed and the page does not move`() = runTest {
        val viewModel = viewModel()
        viewModel.openMenu()
        viewModel.commands.test {
            skipItems(1)
            val isConsumed = viewModel.onRemoteAction(scrollDown, isRepeat = false)

            assertThat(isConsumed).isFalse()
            expectNoEvents()
        }
    }

    @Test
    fun `Given the address input open When a digit is pressed Then it is left to the text field`() = runTest {
        bookmarks.seed("https://one.example/")
        val viewModel = viewModel()
        viewModel.openAddressInput()

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenFavorite(1), isRepeat = false)

        assertThat(isConsumed).isFalse()
        assertThat(viewModel.layers.value.addressInput).isNotNull()
    }

    @Test
    fun `Given a text field of the page focused When a digit, Search or Channel is pressed Then the key is left to the page`() = runTest {
        bookmarks.seed("https://one.example/")
        val viewModel = viewModel()
        viewModel.commands.test {
            skipItems(1)
            val typed = listOf(RemoteAction.OpenFavorite(1), RemoteAction.OpenSearch, scrollDown)
            val consumed = typed.map { viewModel.onRemoteAction(it, isRepeat = false, isPageTextFieldFocused = true) }

            assertThat(consumed).containsExactly(false, false, false)
            assertThat(viewModel.layers.value.addressInput).isNull()
            expectNoEvents()
        }
    }

    @Test
    fun `Given a text field of the page focused When digit 1 reaches the browser screen Then it goes to the page and no favorite opens`() = runTest {
        bookmarks.seed("https://one.example/")
        val viewModel = viewModel()
        val webView = mockk<WebView>(relaxed = true) {
            every { hasFocus() } returns true
            every { onCheckIsTextEditor() } returns true
        }
        val digitOne = mockk<KeyEvent> {
            every { keyCode } returns KeyEvent.KEYCODE_1
            every { action } returns KeyEvent.ACTION_DOWN
            every { repeatCount } returns 0
        }
        viewModel.commands.test {
            skipItems(1)
            val isConsumed = viewModel.consumesKey(ComposeKeyEvent(digitOne), webView, PageKeyHandler.None)

            assertThat(isConsumed).isFalse()
            expectNoEvents()
        }
    }

    @Test
    fun `Given a text field of the page focused When Play-Pause is pressed Then the video command is still sent`() = runTest {
        val viewModel = viewModel()
        viewModel.commands.test {
            skipItems(1)
            val isConsumed = viewModel.onRemoteAction(togglePlayback, isRepeat = false, isPageTextFieldFocused = true)

            assertThat(isConsumed).isTrue()
            assertThat(awaitItem()).isEqualTo(BrowserCommand.Media(MediaCommand.TogglePlayback))
        }
    }

    @Test
    fun `Given a video in fullscreen When a channel or media key reaches the page Then nothing happens under the player`() = runTest {
        val viewModel = viewModel()
        viewModel.onFullscreenShown()
        viewModel.commands.test {
            skipItems(1)
            val isScrollConsumed = viewModel.onRemoteAction(scrollDown, isRepeat = false)
            val isMediaConsumed = viewModel.onRemoteAction(togglePlayback, isRepeat = false)

            assertThat(isScrollConsumed).isFalse()
            assertThat(isMediaConsumed).isFalse()
            expectNoEvents()
        }
    }

    @Test
    fun `Given the search key When it is pressed on a page Then the address input opens prefilled with the page address`() = runTest {
        val viewModel = viewModel()

        val isConsumed = viewModel.onRemoteAction(RemoteAction.OpenSearch, isRepeat = false)

        assertThat(isConsumed).isTrue()
        val request = viewModel.layers.value.addressInput
        assertThat(request?.mode).isEqualTo(SearchMode.Browse)
        assertThat(request?.initialText).isEqualTo(url)
    }

    @Test
    fun `Given the info key When it is pressed Then the browser menu opens`() = runTest {
        val viewModel = viewModel()

        viewModel.onRemoteAction(RemoteAction.OpenMenu, isRepeat = false)

        assertThat(viewModel.layers.value.isMenuOpen).isTrue()
    }

    @Test
    fun `Given two favorites When digit 2 is pressed Then the second favorite is loaded and the interface returns to the page`() = runTest {
        bookmarks.seed("https://one.example/")
        bookmarks.seed("https://two.example/")
        val viewModel = viewModel()
        viewModel.enterInterfaceMode()
        viewModel.commands.test {
            skipItems(1)
            viewModel.onRemoteAction(RemoteAction.OpenFavorite(2), isRepeat = false)

            assertThat(awaitItem()).isEqualTo(BrowserCommand.Load("https://two.example/"))
            assertThat(viewModel.layers.value.isInterfaceMode).isFalse()
        }
    }

    @Test
    fun `Given one favorite When digit 5 is pressed Then nothing is loaded`() = runTest {
        bookmarks.seed("https://one.example/")
        val viewModel = viewModel()
        viewModel.commands.test {
            skipItems(1)
            viewModel.onRemoteAction(RemoteAction.OpenFavorite(5), isRepeat = false)

            expectNoEvents()
        }
    }

    @Test
    fun `Given a video in fullscreen When Play and Pause keys are pressed Then the player gets the matching command`() {
        assertThat(FullscreenKeys.commandFor(KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.ACTION_DOWN, 0)).isEqualTo(MediaCommand.Play)
        assertThat(FullscreenKeys.commandFor(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.ACTION_DOWN, 0)).isEqualTo(MediaCommand.Pause)
        assertThat(FullscreenKeys.commandFor(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.ACTION_DOWN, 4)).isEqualTo(MediaCommand.SeekForward)
        assertThat(FullscreenKeys.commandFor(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.ACTION_DOWN, 4)).isNull()
    }

    @Test
    fun `Given a video in fullscreen When Channel keys are pressed Then the player does not take them`() {
        assertThat(FullscreenKeys.isPlayerKey(KeyEvent.KEYCODE_CHANNEL_DOWN)).isFalse()
        assertThat(FullscreenKeys.isPlayerKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)).isTrue()
    }
}
