package com.openctv.browser.features.browser

import android.os.Message
import android.webkit.WebResourceResponse
import app.cash.turbine.Event
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.webview.CosmeticSelection
import com.openctv.browser.core.webview.HttpAuthMemory
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.PointerAwareWebView
import com.openctv.browser.core.webview.RequestInterceptor
import com.openctv.browser.core.webview.SecureWebViewClient
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.core.webview.webRequest
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.PageRefresh
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.ui.BrowserViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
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

/** Bloqueur vu depuis la page : le choix du menu s'applique tout de suite, un pop-up refusé ne dérange ni la page ni un lien suivi. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserAdBlockTest {
    private val page = "https://www.arte.tv/fr/"
    private val link = "https://www.arte.tv/fr/videos/"
    private val otherLink = "https://www.arte.tv/fr/direct/"
    private val form = "https://www.arte.tv/fr/recherche/"
    private val typed = "https://france.tv/"
    private val adPopup = "https://www.popads.example/land?id=1"
    private val saved = Resource.Success(Unit)

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /**
     * Le vrai client de la WebView devant l'écran, et le moteur tel que Chromium se comporte : il n'attend qu'une navigation à la
     * fois, et la suivante annule la précédente avant même de demander à l'app s'il peut la suivre.
     */
    private inner class Engine(private val viewModel: BrowserViewModel) {
        private val webView = mockk<PointerAwareWebView>(relaxed = true)
        private val blocker = object : RequestInterceptor {
            override fun intercept(requestUrl: String, pageUrl: String?, isMainFrame: Boolean): WebResourceResponse? = null
            override fun refusesPopup(targetUrl: String, pageUrl: String) = targetUrl == adPopup
        }
        private val client = SecureWebViewClient(
            viewModel, blocker, FakeSecurityExceptions(), cosmetics = { CosmeticSelection.EMPTY }, HttpAuthMemory { },
        )
        private var awaited: String? = null

        /** La page mène à [url] : lien, `window.open`, `location.href`. Les fins de chargement et la progression suivent, en file. */
        fun follow(url: String, hasGesture: Boolean = true) {
            val replaced = awaited
            val isRefused = client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true, hasGesture = hasGesture))
            awaited = url.takeUnless { isRefused }
            replaced?.let { client.onPageFinished(webView, it) }
            if (isRefused) client.onPageFinished(webView, url)
            viewModel.onProgressChanged(if (isRefused) 100 else 10)
        }

        /** L'ordre de l'écran arrive au moteur après coup, et annule lui aussi la navigation en attente. */
        fun load(url: String) {
            awaited = url
            viewModel.onProgressChanged(10)
        }

        /** La page envoie un formulaire : jamais soumis à l'app, il ne se voit qu'à sa requête, sur un thread de fond. */
        fun sendForm(url: String) {
            val posted = slot<Runnable>()
            every { webView.post(capture(posted)) } returns true
            awaited = url
            client.shouldInterceptRequest(webView, webRequest(url, isMainFrame = true, method = "POST"))
            viewModel.onProgressChanged(10)
            posted.captured.run()
        }

        /** Le serveur répond à la navigation en attente, s'il y en a encore une. */
        fun answer() {
            val url = awaited ?: return
            awaited = null
            client.onPageStarted(webView, url, null)
            client.doUpdateVisitedHistory(webView, url, false)
            viewModel.onProgressChanged(100)
            client.onPageFinished(webView, url)
        }

        /** `reload()` d'une page issue d'un formulaire : le moteur demande s'il peut le renvoyer. */
        fun reloadForm(dontResend: Message, resend: Message) = client.onFormResubmission(webView, dontResend, resend)
    }

    private class OpenPage(val viewModel: BrowserViewModel, val engine: Engine)

    private suspend fun openPage(): OpenPage {
        val viewModel = BrowserViewModel(page, FakeBookmarks()).apply { onWebViewReady() }
        val engine = Engine(viewModel)
        engine.load(page)
        engine.answer()
        viewModel.commandsSoFar()
        return OpenPage(viewModel, engine)
    }

    /** Ordres envoyés à la vue depuis le dernier appel. */
    private suspend fun BrowserViewModel.commandsSoFar(): List<BrowserCommand> {
        lateinit var sent: List<Event<BrowserCommand>>
        commands.test { sent = cancelAndConsumeRemainingEvents() }
        return sent.filterIsInstance<Event.Item<BrowserCommand>>().map { it.value }
    }

    /** Le délai de relance passe et la vue exécute ce qui l'attend, comme dans l'écran ; renvoie les adresses chargées. */
    private suspend fun TestScope.runCommands(opened: OpenPage): List<String> {
        advanceTimeBy(BrowserViewModel.RELAUNCH_DELAY)
        runCurrent()
        val loaded = opened.viewModel.commandsSoFar().filterIsInstance<BrowserCommand.Load>().map { it.url }
        loaded.forEach(opened.engine::load)
        return loaded
    }

    private fun turnedOff(refresh: PageRefresh, site: String = "arte.tv") =
        BrowserNotice.AdBlockChanged(isEnabled = false, site, refresh)

    // --- Bloqueur coupé ou remis depuis le menu

    @Test
    fun `Given a page broken by the blocker When the user turns it off for the site Then the menu closes and the page is said refreshed once it is back`() =
        runTest {
            val viewModel = openPage().viewModel
            viewModel.openMenu()

            viewModel.onAdBlockToggled(isEnabled = false, saved)

            assertThat(viewModel.commandsSoFar()).containsExactly(BrowserCommand.Reload)
            assertThat(viewModel.layers.value.isMenuOpen).isFalse()
            assertThat(viewModel.notice.value).isEqualTo(turnedOff(PageRefresh.Requested))
            viewModel.onPageStarted(page)
            assertThat(viewModel.notice.value).isEqualTo(turnedOff(PageRefresh.Done))
        }

    @Test
    fun `Given the blocker turned off for a site When its page does not come back or another one opens Then it is never said refreshed`() =
        runTest {
            val failed = openPage().viewModel
            failed.onAdBlockToggled(isEnabled = false, saved)
            failed.onLoadError(WebLoadError(page, LoadErrorCause.Unreachable))
            assertThat(failed.notice.value).isEqualTo(turnedOff(PageRefresh.Requested))

            val left = openPage().viewModel
            left.onAdBlockToggled(isEnabled = false, saved)
            left.onPageStarted(typed)
            assertThat(left.notice.value).isEqualTo(turnedOff(PageRefresh.Requested))
        }

    @Test
    fun `Given a page that comes from a form When the user turns the blocker off Then the form is not sent again and the message says the page stays`() =
        runTest {
            val opened = openPage()
            val dontResend = mockk<Message>(relaxed = true)
            val resend = mockk<Message>(relaxed = true)

            opened.viewModel.onAdBlockToggled(isEnabled = false, saved)
            opened.engine.reloadForm(dontResend, resend)

            verify(exactly = 1) { dontResend.sendToTarget() }
            verify(exactly = 0) { resend.sendToTarget() }
            assertThat(opened.viewModel.notice.value).isEqualTo(turnedOff(PageRefresh.RefusedForForm))
            assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        }

    @Test
    fun `Given a page that comes from a form When the user refreshes it Then the form is not sent again and a message explains why nothing moved`() =
        runTest {
            val opened = openPage()
            val dontResend = mockk<Message>(relaxed = true)
            val resend = mockk<Message>(relaxed = true)

            opened.viewModel.onReloadOrStop()
            opened.engine.reloadForm(dontResend, resend)

            verify(exactly = 1) { dontResend.sendToTarget() }
            verify(exactly = 0) { resend.sendToTarget() }
            assertThat(opened.viewModel.commandsSoFar()).containsExactly(BrowserCommand.Reload)
            assertThat(opened.viewModel.notice.value).isEqualTo(BrowserNotice.FormNotResent)
            assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        }

    @Test
    fun `Given the choice could not be saved When the menu reports it Then the page is not reloaded and a brief message explains it`() =
        runTest {
            val viewModel = openPage().viewModel
            viewModel.openMenu()

            viewModel.onAdBlockToggled(isEnabled = false, Resource.Error("disk"))

            assertThat(viewModel.commandsSoFar()).isEmpty()
            assertThat(viewModel.layers.value.isMenuOpen).isTrue()
            assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.AdBlockFailed)
            advanceTimeBy(BrowserViewModel.NOTICE_DURATION)
            runCurrent()
            assertThat(viewModel.notice.value).isNull()
        }

    @Test
    fun `Given a typed address still awaited When the user turns the blocker off for it Then the page behind is not reloaded and nothing is said refreshed`() =
        runTest {
            val opened = openPage()
            opened.viewModel.onAddressChosen(typed)
            opened.engine.load(typed)

            opened.viewModel.onAdBlockToggled(isEnabled = false, saved)

            assertThat(opened.viewModel.commandsSoFar()).containsExactly(BrowserCommand.Load(typed))
            assertThat(opened.viewModel.pageUrl.value).isEqualTo(typed)
            opened.engine.answer()
            assertThat(opened.viewModel.notice.value).isEqualTo(turnedOff(PageRefresh.None, "france.tv"))
        }

    @Test
    fun `Given a page that failed to load When the user turns the blocker off for it Then its address is tried again`() = runTest {
        val viewModel = openPage().viewModel
        viewModel.onLoadError(WebLoadError(page, LoadErrorCause.Unreachable))

        viewModel.onAdBlockToggled(isEnabled = false, saved)

        assertThat(viewModel.commandsSoFar()).containsExactly(BrowserCommand.Load(page))
        assertThat(viewModel.notice.value).isEqualTo(turnedOff(PageRefresh.None))
    }

    @Test
    fun `Given an http warning on screen When the user turns the blocker off for its site Then the warning stays and nothing is said refreshed`() =
        runTest {
            val viewModel = openPage().viewModel
            viewModel.onAddressChosen("http://192.168.1.10/")
            val warning = viewModel.pageState.value

            viewModel.onAdBlockToggled(isEnabled = false, saved)

            assertThat(viewModel.commandsSoFar()).isEmpty()
            assertThat(viewModel.pageState.value).isEqualTo(warning)
            assertThat(viewModel.notice.value).isEqualTo(turnedOff(PageRefresh.None, "192.168.1.10"))
        }

    // --- Pop-up publicitaire refusé

    @Test
    fun `Given a page on screen When an ad popup is refused Then the page stays and a brief message names the ad site`() = runTest {
        val opened = openPage()

        opened.engine.follow(adPopup)

        assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(opened.viewModel.pageUrl.value).isEqualTo(page)
        assertThat(opened.viewModel.notice.value).isEqualTo(BrowserNotice.AdPopupRefused("popads.example"))
        assertThat(opened.viewModel.commandsSoFar()).isEmpty()
    }

    @Test
    fun `Given a clicked link on its way When the same click also opens an ad popup Then the link lost by the engine is asked again and opens`() =
        runTest {
            val opened = openPage()
            opened.engine.follow(link)

            opened.engine.follow(adPopup)

            assertThat(opened.viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)
            assertThat(opened.viewModel.pageUrl.value).isEqualTo(page)
            assertThat(opened.viewModel.notice.value).isEqualTo(BrowserNotice.AdPopupRefused("popads.example"))
            assertThat(runCommands(opened)).containsExactly(link)
            opened.engine.answer()
            assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
            assertThat(opened.viewModel.pageUrl.value).isEqualTo(link)
        }

    @Test
    fun `Given a clicked link on its way When the same click opens several ad popups Then the link is still asked again once and opens`() = runTest {
        val opened = openPage()
        opened.engine.follow(link)

        opened.engine.follow(adPopup)
        opened.engine.follow(adPopup)

        assertThat(runCommands(opened)).containsExactly(link)
        opened.engine.answer()
        assertThat(opened.viewModel.pageUrl.value).isEqualTo(link)
    }

    @Test
    fun `Given a link already asked again When an ad popup takes its place once more Then it is given up and the page is back`() = runTest {
        val opened = openPage()
        opened.engine.follow(link)
        opened.engine.follow(adPopup)
        runCommands(opened)

        opened.engine.follow(adPopup)

        assertThat(runCommands(opened)).isEmpty()
        assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(opened.viewModel.pageUrl.value).isEqualTo(page)
    }

    @Test
    fun `Given a page that keeps leading to one link and to an ad When the popups are refused Then the link is asked again only once`() = runTest {
        val opened = openPage()
        opened.engine.follow(link)
        opened.engine.follow(adPopup)
        assertThat(runCommands(opened)).containsExactly(link)

        opened.engine.follow(link)
        opened.engine.follow(adPopup)

        assertThat(runCommands(opened)).isEmpty()
        assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
    }

    /** Sinon une page obtiendrait que l'app ouvre une adresse de son choix, avec tous les cookies de ce site. */
    @Test
    fun `Given a page leading somewhere by itself When it then opens an ad popup Then the app never asks that address on its behalf`() = runTest {
        val opened = openPage()
        opened.engine.follow(link, hasGesture = false)

        opened.engine.follow(adPopup, hasGesture = false)

        assertThat(runCommands(opened)).isEmpty()
        assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
    }

    @Test
    fun `Given a slow link lost to an ad popup When the user's next click leads elsewhere Then that page opens and the lost link never replaces it`() =
        runTest {
            val nextClicks = mapOf<String, (Engine) -> Unit>(
                otherLink to { it.follow(otherLink) },
                // Demandé de nouveau par la page elle-même : le relancer annulerait une demande déjà partie.
                link to { it.follow(link) },
                form to { it.sendForm(form) },
            )

            nextClicks.forEach { (expected, click) ->
                val opened = openPage()
                opened.engine.follow(link)
                opened.engine.follow(adPopup)

                click(opened.engine)

                assertThat(expected to runCommands(opened)).isEqualTo(expected to emptyList<String>())
                opened.engine.answer()
                assertThat(opened.viewModel.pageUrl.value).isEqualTo(expected)
            }
        }

    @Test
    fun `Given a lost link about to be asked again When the user clicks another link just before the view does it Then only this other link opens`() =
        runTest {
            val opened = openPage()
            opened.engine.follow(link)
            opened.engine.follow(adPopup)
            // L'ordre est déjà donné : il attend que la vue l'exécute.
            advanceTimeBy(BrowserViewModel.RELAUNCH_DELAY)
            runCurrent()

            opened.engine.follow(otherLink)

            assertThat(runCommands(opened)).isEmpty()
            opened.engine.answer()
            assertThat(opened.viewModel.pageUrl.value).isEqualTo(otherLink)
        }

    @Test
    fun `Given a lost link about to be asked again When the user's next click shows an http warning Then the link never replaces the warning`() = runTest {
        val opened = openPage()
        opened.engine.follow(link)
        opened.engine.follow(adPopup)

        opened.engine.follow("http://192.168.1.10/")

        assertThat(runCommands(opened)).isEmpty()
        assertThat((opened.viewModel.pageState.value as PageState.Error).warning).isNotNull()
    }

    @Test
    fun `Given a slow link then a form sent instead When an ad popup takes its place Then neither is asked again and the page is back`() = runTest {
        val opened = openPage()
        opened.engine.follow(link)
        opened.engine.sendForm(form)

        opened.engine.follow(adPopup)

        assertThat(runCommands(opened)).isEmpty()
        assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
        assertThat(opened.viewModel.pageUrl.value).isEqualTo(page)
    }

    @Test
    fun `Given a lost link When the user presses Back before or after it is asked again Then it stops and the page is back`() = runTest {
        val before = openPage()
        before.engine.follow(link)
        before.engine.follow(adPopup)
        before.viewModel.onBack(canGoBack = false)
        assertThat(before.viewModel.commandsSoFar()).containsExactly(BrowserCommand.Stop)
        assertThat(runCommands(before)).isEmpty()
        assertThat(before.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))

        val after = openPage()
        after.engine.follow(link)
        after.engine.follow(adPopup)
        runCommands(after)
        after.viewModel.onBack(canGoBack = false)
        assertThat(after.viewModel.commandsSoFar()).containsExactly(BrowserCommand.Stop)
        assertThat(after.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
    }

    @Test
    fun `Given a link asked again When the server gives no page Then the page is back as for any link`() = runTest {
        val opened = openPage()
        opened.engine.follow(link)
        opened.engine.follow(adPopup)
        runCommands(opened)

        opened.viewModel.onProgressChanged(100)

        assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
    }

    @Test
    fun `Given a form, a typed address or a previous page on its way When an ad popup takes its place Then it is not asked again and the page is back`() =
        runTest {
            val awaited = mapOf<String, (OpenPage) -> Unit>(
                "form" to { it.viewModel.onProgressChanged(10) },
                "form redirected" to {
                    it.viewModel.onProgressChanged(10)
                    it.viewModel.onNavigationRequested(link, isRedirect = true)
                },
                "typed address" to { it.viewModel.onAddressChosen(typed) },
                "previous page" to { it.viewModel.onBack(canGoBack = true) },
            )

            awaited.forEach { (name, start) ->
                val opened = openPage()
                start(opened)
                advanceTimeBy(BrowserViewModel.ANNOUNCE_DELAY)
                runCurrent()
                opened.viewModel.commandsSoFar()

                opened.viewModel.onAdPopupRefused(adPopup)

                assertThat(runCommands(opened)).isEmpty()
                assertThat(opened.viewModel.pageState.value).isEqualTo(PageState.Loaded("arte.tv"))
                assertThat(name to opened.viewModel.pageUrl.value).isEqualTo(name to page)
            }
        }

    @Test
    fun `Given a security warning on screen When the page behind opens an ad popup Then the warning stays alone`() = runTest {
        val opened = openPage()
        opened.viewModel.onAddressChosen("http://192.168.1.10/")
        val warning = opened.viewModel.pageState.value

        opened.engine.follow(adPopup)

        assertThat(opened.viewModel.pageState.value).isEqualTo(warning)
        assertThat(opened.viewModel.notice.value).isNull()
    }
}
