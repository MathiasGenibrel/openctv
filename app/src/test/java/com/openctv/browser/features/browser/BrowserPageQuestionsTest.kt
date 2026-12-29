package com.openctv.browser.features.browser

import androidx.lifecycle.ViewModelStore
import app.cash.turbine.Event
import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.webview.HttpAuthRequest
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.ProtectedMediaRequest
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.BrowserNotice
import com.openctv.browser.features.browser.domain.PageQuestion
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

/** Vidéo protégée et mot de passe HTTP : ce que la page demande, ce que l'utilisateur répond, et ce que le moteur reçoit. */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserPageQuestionsTest {
    private val replay = "https://www.replay.example/film"
    private val player = "https://lecteur.example/"
    private val playerSite = SiteException.ProtectedMedia("lecteur.example")
    private val nas = "https://nas.maison/"
    private val nasUi = "https://nas.maison/ui/"
    private val exceptions = FakeSecurityExceptions()

    /** Réponses reçues par le moteur, dans l'ordre. */
    private val answers = mutableListOf<String>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun openedAt(url: String) =
        BrowserViewModel(url, FakeBookmarks(), securityExceptions = exceptions).apply { onWebViewReady() }

    private fun BrowserViewModel.display(url: String) {
        onPageStarted(url)
        onUrlChanged(url, canGoBack = false, canGoForward = false)
        onProgressChanged(100)
        onPageFinished(url)
    }

    private fun shown(url: String) = openedAt(url).apply { display(url) }

    private val BrowserViewModel.question get() = layers.value.pageQuestion

    private fun BrowserViewModel.askVideo(name: String = "video", origin: String = player) =
        ProtectedMediaRequest(origin) { isGranted -> answers += "$name:${if (isGranted) "granted" else "denied"}" }
            .also(::onProtectedMediaRequested)

    private fun BrowserViewModel.askPassword(
        name: String = "page",
        host: String = "nas.maison",
        isForPage: Boolean = true,
        isRetry: Boolean = false,
        realm: String = "zone",
        isInClear: Boolean = false,
    ) = HttpAuthRequest(
        host, realm, isForPage, isInClear, isRetry,
        onProceed = { user, password -> answers += "$name:$user/$password" },
        onCancel = { stopsPage -> answers += if (stopsPage) "$name:stopped" else "$name:cancelled" },
    ).also(::onHttpAuthRequested)

    /** Ordres envoyés à la vue depuis le dernier appel. */
    private suspend fun BrowserViewModel.commandsSoFar(): List<BrowserCommand> {
        lateinit var sent: List<Event<BrowserCommand>>
        commands.test { sent = cancelAndConsumeRemainingEvents() }
        return sent.filterIsInstance<Event.Item<BrowserCommand>>().map { it.value }
    }

    // --- Vidéo protégée

    @Test
    fun `Given a player embedded in a page When it wants a protected video Then the user is told which site asks and nothing is granted yet`() {
        val viewModel = shown(replay)

        viewModel.askVideo()

        assertThat(viewModel.question).isEqualTo(PageQuestion.ProtectedMedia(playerSite, pageHost = "www.replay.example"))
        assertThat(viewModel.layers.value.isPageQuestionShown).isTrue()
        assertThat(answers).isEmpty()
    }

    @Test
    fun `Given a question about a protected video When the user allows it this time Then the site gets it and is not remembered on the TV`() {
        val viewModel = shown(replay)
        viewModel.askVideo("first")
        viewModel.askVideo("second")

        viewModel.allowProtectedMedia(viewModel.question as PageQuestion.ProtectedMedia, isRemembered = false)
        viewModel.askVideo("later")

        assertThat(answers).containsExactly("first:granted", "second:granted", "later:granted").inOrder()
        assertThat(exceptions.requests).containsExactly(playerSite to false)
        assertThat(viewModel.question).isNull()
    }

    @Test
    fun `Given a question about a protected video When the user always allows it Then it is remembered, even in the pages of another site`() {
        val viewModel = shown(replay)
        viewModel.askVideo()

        viewModel.allowProtectedMedia(viewModel.question as PageQuestion.ProtectedMedia, isRemembered = true)
        assertThat(exceptions.requests).containsExactly(playerSite to true)

        val nextVisit = shown("https://autre.example/")
        nextVisit.askVideo("next")
        nextVisit.askVideo("other port", origin = "https://lecteur.example:8443")

        assertThat(answers).containsExactly("video:granted", "next:granted")
        assertThat((nextVisit.question as PageQuestion.ProtectedMedia).site.host).isEqualTo("lecteur.example:8443")
    }

    @Test
    fun `Given the choice cannot be written on the TV When the user always allows a video Then it plays and a message says it is not remembered`() {
        exceptions.failure = "disque plein"
        val viewModel = shown(replay)
        viewModel.askVideo()

        viewModel.allowProtectedMedia(viewModel.question as PageQuestion.ProtectedMedia, isRemembered = true)

        assertThat(answers).containsExactly("video:granted")
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.SecurityExceptionNotSaved)
    }

    @Test
    fun `Given a question about a protected video When the user presses Back Then it is refused and a page that insists is not heard until it is reloaded`() {
        val viewModel = shown(replay)
        viewModel.askVideo("first")

        viewModel.onBack(canGoBack = true)
        viewModel.askVideo("again")
        viewModel.display("https://www.replay.example/autre")
        viewModel.askVideo("next page")

        assertThat(answers).containsExactly("first:denied", "again:denied", "next page:denied").inOrder()
        assertThat(viewModel.question).isNull()
        assertThat(viewModel.notice.value).isEqualTo(BrowserNotice.ProtectedMediaRefused("lecteur.example"))
        assertThat(exceptions.requests).isEmpty()

        viewModel.onReloadOrStop()
        viewModel.askVideo("after reload")
        assertThat(viewModel.question).isNotNull()
    }

    @Test
    fun `Given a page or a frame that is not https When it wants a protected video Then it is refused without a question`() {
        exceptions.allowed += setOf(SiteException.Http("nas.maison"), playerSite)

        shown(replay).askVideo("http frame", origin = "http://lecteur.example/")
        shown(replay).askVideo("no origin", origin = "null")
        shown("http://nas.maison/").askVideo("http page")

        assertThat(answers).containsExactly("http frame:denied", "no origin:denied", "http page:denied").inOrder()
    }

    @Test
    fun `Given a question on screen When its answer comes for another site Then nobody is allowed`() {
        val viewModel = shown(replay)
        val withdrawn = viewModel.askVideo("first")
        val staleQuestion = viewModel.question as PageQuestion.ProtectedMedia
        viewModel.askVideo("other", origin = "https://autre-lecteur.example/")

        withdrawn.withdraw()
        viewModel.onProtectedMediaWithdrawn(withdrawn)
        viewModel.allowProtectedMedia(staleQuestion, isRemembered = true)

        assertThat(answers).isEmpty()
        assertThat(exceptions.requests).isEmpty()
        assertThat((viewModel.question as PageQuestion.ProtectedMedia).site.host).isEqualTo("autre-lecteur.example")
    }

    @Test
    fun `Given a question of the page When the page is left, fails, dies or its screen closes Then it goes away with exactly one refusal`() {
        val endings = mapOf<String, (BrowserViewModel) -> Unit>(
            "left" to { it.onPageStarted("https://autre.example/") },
            "failed" to { it.onLoadError(WebLoadError("https://autre.example/", LoadErrorCause.Unreachable)) },
            "dead" to { it.onRendererGone() },
            "recreated" to { it.onWebViewReady() },
            "other address" to { it.onAddressChosen("https://autre.example/") },
            "closed" to { ViewModelStore().apply { put("browser", it) }.clear() },
        )

        endings.forEach { (name, end) ->
            val viewModel = shown(replay)
            val request = viewModel.askVideo(name)
            end(viewModel)
            request.dismiss()
            assertThat(viewModel.question).isNull()
        }

        assertThat(answers).isEqualTo(endings.keys.map { "$it:denied" })
    }

    @Test
    fun `Given an error screen over a page When this hidden page wants a protected video Then the user is not asked about it`() {
        val viewModel = shown(replay)
        viewModel.onLoadError(WebLoadError("https://autre.example/", LoadErrorCause.Unreachable))

        viewModel.askVideo()

        assertThat(viewModel.question).isNull()
        assertThat(answers).containsExactly("video:denied")
    }

    // --- Surcouches déjà ouvertes

    @Test
    fun `Given the menu open When the page asks a question Then the menu keeps the focus and the question shows once it closes`() {
        val viewModel = shown(replay)
        viewModel.openMenu()

        viewModel.askVideo()
        assertThat(viewModel.layers.value.isPageQuestionShown).isFalse()

        viewModel.onBack(canGoBack = true)
        assertThat(viewModel.layers.value.isMenuOpen).isFalse()
        assertThat(viewModel.layers.value.isPageQuestionShown).isTrue()
        assertThat(answers).isEmpty()
    }

    @Test
    fun `Given a video in fullscreen When the page asks a question Then the fullscreen gives way to it`() = runTest {
        val viewModel = shown(replay)
        viewModel.onFullscreenShown()
        viewModel.commandsSoFar()

        viewModel.askVideo()

        assertThat(viewModel.commandsSoFar()).containsExactly(BrowserCommand.ExitFullscreen)
        viewModel.onFullscreenHidden()
        assertThat(viewModel.layers.value.isPageQuestionShown).isTrue()
    }

    @Test
    fun `Given a question on screen When the page goes fullscreen over it Then the fullscreen gives way, but not without a question`() = runTest {
        val viewModel = shown(replay)
        viewModel.onFullscreenShown()
        viewModel.onFullscreenHidden()
        assertThat(viewModel.commandsSoFar()).doesNotContain(BrowserCommand.ExitFullscreen)

        viewModel.askVideo()
        viewModel.onFullscreenShown()

        assertThat(viewModel.commandsSoFar()).containsExactly(BrowserCommand.ExitFullscreen)
    }

    // --- Mot de passe HTTP

    private val signIn get() = PageQuestion.SignIn("nas.maison", "zone", isForPage = true, isInClear = false)

    @Test
    fun `Given a NAS that asks for a password When the user signs in Then its page loads and nothing of it stays in the state`() {
        val viewModel = openedAt(nas)
        viewModel.askPassword()
        assertThat(viewModel.question).isEqualTo(signIn)

        viewModel.signIn(signIn, "admin", "secret")

        assertThat(answers).containsExactly("page:admin/secret")
        assertThat(viewModel.question).isNull()
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)
        viewModel.display(nas)
        assertThat(viewModel.layers.value.toString()).doesNotContain("secret")
        assertThat(viewModel.pageUrl.value).isEqualTo(nas)
    }

    @Test
    fun `Given a wrong password When the server refuses it Then the question comes back with a message each time and nothing is sent by itself`() {
        val viewModel = openedAt(nas)
        viewModel.askPassword("first")
        viewModel.signIn(signIn, "admin", "faux")

        viewModel.askPassword("second", isRetry = true)
        val refusedOnce = viewModel.question as PageQuestion.SignIn
        assertThat(refusedOnce).isEqualTo(signIn.copy(rejectedCount = 1, user = "admin"))
        assertThat(answers).containsExactly("first:admin/faux")

        viewModel.signIn(refusedOnce, "admin", "encore faux")
        viewModel.askPassword("third", isRetry = true)
        assertThat((viewModel.question as PageQuestion.SignIn).rejectedCount).isEqualTo(2)
        assertThat(answers).containsExactly("first:admin/faux", "second:admin/encore faux").inOrder()
    }

    @Test
    fun `Given a link to a protected page When the user cancels Then the page before comes back with its address`() {
        val viewModel = shown(replay)
        viewModel.onNavigationRequested(nas)
        viewModel.askPassword()

        viewModel.onBack(canGoBack = false)

        assertThat(answers).containsExactly("page:stopped")
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("replay.example"))
        assertThat(viewModel.pageUrl.value).isEqualTo(replay)
        assertThat(viewModel.question).isNull()
    }

    @Test
    fun `Given a NAS home page that only leads to a protected one When the user cancels Then a clear error replaces the empty page each time`() = runTest {
        val viewModel = shown(nas)
        viewModel.onNavigationRequested(nasUi, hasGesture = false)
        viewModel.onNavigationRequested("${nasUi}index", isRedirect = true)
        viewModel.askPassword("first")

        viewModel.onBack(canGoBack = false)

        val protectedPage = PageState.Error("nas.maison", LoadErrorCause.PasswordRequired)
        assertThat(viewModel.pageState.value).isEqualTo(protectedPage)
        assertThat(viewModel.pageUrl.value).isEqualTo("${nasUi}index")
        viewModel.commandsSoFar()

        viewModel.retry()
        assertThat(viewModel.commandsSoFar()).containsExactly(BrowserCommand.Load("${nasUi}index"))
        viewModel.askPassword("again")
        assertThat(viewModel.question).isEqualTo(signIn)
        viewModel.refusePageQuestion()
        assertThat(viewModel.pageState.value).isEqualTo(protectedPage)
        assertThat(answers).containsExactly("first:stopped", "again:stopped").inOrder()
    }

    @Test
    fun `Given the error of a protected page opened by an empty one When the user presses Back Then the empty page is skipped`() = runTest {
        val expected = mapOf(true to BrowserCommand.GoBack, false to BrowserCommand.Close)

        expected.forEach { (canGoBack, command) ->
            val viewModel = shown(nas)
            viewModel.onNavigationRequested(nasUi, hasGesture = false)
            viewModel.askPassword()
            viewModel.refusePageQuestion()
            viewModel.commandsSoFar()

            viewModel.onBack(canGoBack)

            assertThat(viewModel.commandsSoFar()).containsExactly(command)
        }
    }

    @Test
    fun `Given a protected page opened first When the user cancels Then a clear error replaces the empty page and Retry asks again`() {
        val viewModel = openedAt(nas)
        viewModel.askPassword("first")

        viewModel.refusePageQuestion()
        // Le moteur annonce l'arrêt après coup : l'écran d'erreur garde sa cause.
        viewModel.onProgressChanged(100)
        viewModel.onPageFinished(nas)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("nas.maison", LoadErrorCause.PasswordRequired))
        viewModel.retry()
        viewModel.askPassword("again")
        assertThat(viewModel.question).isEqualTo(signIn)
        assertThat(answers).containsExactly("first:stopped")
    }

    @Test
    fun `Given a page whose images are protected When the user signs in Then all of them get the password`() {
        val viewModel = shown(nas)
        viewModel.askPassword("one", isForPage = false)
        viewModel.askPassword("two", isForPage = false)
        viewModel.askPassword("elsewhere", isForPage = false, realm = "autre zone")

        viewModel.signIn(viewModel.question as PageQuestion.SignIn, "admin", "secret")

        assertThat(answers).containsExactly("one:admin/secret", "two:admin/secret").inOrder()
        assertThat((viewModel.question as PageQuestion.SignIn).realm).isEqualTo("autre zone")
    }

    @Test
    fun `Given a page whose images are protected When the user cancels Then it stays and never asks again by itself, even if it reloads`() {
        val viewModel = shown(nas)
        viewModel.askPassword("one", isForPage = false)

        viewModel.refusePageQuestion()
        viewModel.askPassword("two", isForPage = false)
        viewModel.display(nas)
        viewModel.askPassword("reloaded", isForPage = false)
        viewModel.display("https://nas.maison/photos")
        viewModel.askPassword("next page", isForPage = false)

        assertThat(answers).containsExactly("one:cancelled", "two:cancelled", "reloaded:cancelled", "next page:cancelled").inOrder()
        assertThat(viewModel.question).isNull()
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
    }

    @Test
    fun `Given a password refused for the images of a page When the user refreshes it, opens it again or follows a link to a protected page Then it is asked`() {
        val userActions = listOf<(BrowserViewModel) -> Unit>(
            { it.onReloadOrStop() },
            { it.onAddressChosen(nas) },
        )
        userActions.forEach { act ->
            val viewModel = shown(nas)
            viewModel.askPassword(isForPage = false)
            viewModel.refusePageQuestion()

            act(viewModel)
            viewModel.display(nas)
            viewModel.askPassword(isForPage = false)

            assertThat(viewModel.question).isNotNull()
        }

        val viewModel = shown(nas)
        viewModel.askPassword(isForPage = false)
        viewModel.refusePageQuestion()
        viewModel.onNavigationRequested(nasUi)
        viewModel.askPassword(isForPage = true)
        assertThat(viewModel.question).isEqualTo(signIn)
    }

    @Test
    fun `Given a question for a password When the server drops the page meanwhile Then the question closes and the page before is back`() {
        val viewModel = shown(replay)
        viewModel.onNavigationRequested(nas)
        viewModel.askPassword()

        viewModel.onProgressChanged(100)

        assertThat(viewModel.question).isNull()
        assertThat(answers).containsExactly("page:cancelled")
        assertThat(viewModel.pageUrl.value).isEqualTo(replay)
    }

    @Test
    fun `Given a password typed for a host When another question took its place Then it is not sent`() {
        val viewModel = shown(replay)
        viewModel.onNavigationRequested(nas)
        viewModel.askPassword()
        val stale = viewModel.question as PageQuestion.SignIn
        viewModel.onPageStarted("https://autre.example/")
        viewModel.askPassword("other", host = "autre.example", isForPage = false)

        viewModel.signIn(stale, "admin", "secret")

        assertThat(answers).containsExactly("page:cancelled")
        assertThat((viewModel.question as PageQuestion.SignIn).host).isEqualTo("autre.example")
    }
}
