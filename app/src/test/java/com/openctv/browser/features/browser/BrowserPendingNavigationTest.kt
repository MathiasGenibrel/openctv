package com.openctv.browser.features.browser

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.navmode.NavigationMode
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.SecurityWarning
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.features.browser.domain.BrowserCommand
import com.openctv.browser.features.browser.domain.PageInsecurity
import com.openctv.browser.features.browser.domain.PageState
import com.openctv.browser.features.browser.domain.ReloadAction
import com.openctv.browser.features.browser.domain.ToolbarState
import com.openctv.browser.features.browser.ui.BrowserViewModel
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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

/**
 * Navigation demandée mais pas encore validée par le moteur : ce que voit l'utilisateur pendant l'attente, quand il
 * l'arrête, et quand elle n'aboutit pas. Les rappels suivent l'ordre de Chromium : 10 % à la demande et jusqu'à la réponse,
 * `onPageStarted` puis `onUrlChanged` à la validation, 100 % puis `onPageFinished` à la fin. Une navigation arrêtée sans page
 * donne `onPageFinished` (sauf un téléchargement) puis 100 %. Remplacée par une autre, elle ne donne que son `onPageFinished`,
 * après l'annonce de la nouvelle.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BrowserPendingNavigationTest {

    private val pageA = "http://nas.maison/"
    private val siteB = "https://banque.fr/"
    private val siteC = "https://france.tv/"
    private val bookmarks = FakeBookmarks()
    private val exceptions = FakeSecurityExceptions(SiteException.Http("nas.maison"))
    private val visited = mutableListOf<String>()
    private val lastPages = mutableListOf<String>()
    private val visits = object : PageVisitsContract {
        override suspend fun recordVisit(url: String, title: String): Resource<Unit> {
            visited += url
            return Resource.Success(Unit)
        }
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(url: String) = BrowserViewModel(
        url, bookmarks, onPageVisited = { lastPages += it }, securityExceptions = exceptions, pageVisits = visits,
        navigationModes = FakeNavigationModes("nas.maison"),
    )

    /** Le moteur valide [url] et la charge en entier. */
    private fun BrowserViewModel.display(url: String, canGoBack: Boolean = false) {
        onProgressChanged(10)
        commit(url, canGoBack)
        onProgressChanged(100)
        onPageFinished(url)
    }

    private fun BrowserViewModel.commit(url: String, canGoBack: Boolean = false) {
        onPageStarted(url)
        onUrlChanged(url, canGoBack, canGoForward = false)
    }

    /** [pageA] (HTTP autorisée, en mode éléments) à l'écran ; ordres et enregistrements précédents oubliés. */
    private suspend fun pageAOnScreen(canGoBack: Boolean = false): BrowserViewModel {
        val viewModel = viewModel(pageA)
        viewModel.onWebViewReady()
        viewModel.commands.test { awaitItem() }
        viewModel.display(pageA, canGoBack)
        visited.clear()
        lastPages.clear()
        return viewModel
    }

    private suspend fun BrowserViewModel.shownToolbar(): ToolbarState {
        lateinit var state: ToolbarState
        toolbar.test { state = expectMostRecentItem() }
        return state
    }

    /** Barre, mode de navigation et saisie parlent de [pageA], jamais de l'adresse demandée. */
    private suspend fun BrowserViewModel.assertPageAIsCurrent() {
        assertThat(pageUrl.value).isEqualTo(pageA)
        assertThat(navigationMode.value).isEqualTo(NavigationMode.Elements)
        val toolbar = shownToolbar()
        assertThat(toolbar.site).isEqualTo("nas.maison")
        assertThat(toolbar.isSecure).isFalse()
        assertThat(toolbar.insecurity).isEqualTo(PageInsecurity.Http)
    }

    private fun TestScope.waitForAnnounce() {
        advanceTimeBy(BrowserViewModel.ANNOUNCE_DELAY)
        runCurrent()
    }

    private suspend fun BrowserViewModel.assertCommands(vararg expected: BrowserCommand) = commands.test {
        expected.forEach { assertThat(awaitItem()).isEqualTo(it) }
        expectNoEvents()
    }

    // --- Lien suivi : le chargement se voit avant la réponse du serveur

    @Test
    fun `Given a page on screen When the user follows a link to a slow server Then the progress shows over the page which keeps its address`() = runTest {
        val viewModel = pageAOnScreen()

        viewModel.onNavigationRequested(siteB)
        viewModel.onProgressChanged(10)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0.1f, isPageShown = true))
        viewModel.assertPageAIsCurrent()
        assertThat(viewModel.shownToolbar().reloadAction).isEqualTo(ReloadAction.Stop)
    }

    @Test
    fun `Given a form or a reload that only reports its progress When the server is slow Then the progress shows as well`() = runTest {
        val viewModel = pageAOnScreen()

        viewModel.onProgressChanged(10)
        waitForAnnounce()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0.1f, isPageShown = true))
        viewModel.assertPageAIsCurrent()
    }

    @Test
    fun `Given a form answered without any page When the engine stops Then the progress goes away`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onProgressChanged(10)
        waitForAnnounce()

        viewModel.onPageFinished("https://nas.maison/save")
        viewModel.onProgressChanged(100)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        assertThat(visited).isEmpty()
    }

    @Test
    fun `Given a single-page site When it changes its address in place Then no loading ever shows and the hidden interface stays hidden`() = runTest {
        val viewModel = BrowserViewModel(siteB, bookmarks, hudHideDelay = { 5.seconds })
        backgroundScope.launch { viewModel.hud.collect {} }
        viewModel.onWebViewReady()
        viewModel.display(siteB)
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(viewModel.hud.value.isHidden).isTrue()

        // `pushState` : le moteur annonce un chargement de quelques millisecondes.
        repeat(5) { page ->
            viewModel.onProgressChanged(10)
            viewModel.onUrlChanged("${siteB}page$page", canGoBack = true, canGoForward = false)
            viewModel.onProgressChanged(100)
            advanceTimeBy(200)
        }
        waitForAnnounce()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("banque.fr"))
        assertThat(viewModel.hud.value.isHidden).isTrue()
    }

    @Test
    fun `Given a link waiting for its server When the page arrives Then the bar moves to it and only then`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)

        viewModel.display(siteB, canGoBack = true)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("banque.fr"))
        assertThat(viewModel.shownToolbar().isSecure).isTrue()
        assertThat(visited).containsExactly(siteB)
    }

    @Test
    fun `Given a link that downloads a file When the engine stops without any page Then the progress goes away and the page stays`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested("https://nas.maison/notice.pdf")
        viewModel.onProgressChanged(10)

        // Un téléchargement ne « termine » aucune page : seul 100 % le dit.
        viewModel.onProgressChanged(100)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
        assertThat(visited).isEmpty()
    }

    @Test
    fun `Given a link answered without any page or refused When the engine ends it Then the page stays and nothing is recorded`() = runTest {
        val viewModel = pageAOnScreen()

        // Réponse 204.
        viewModel.onNavigationRequested(siteB)
        viewModel.onProgressChanged(10)
        viewModel.onPageFinished(siteB)
        viewModel.onProgressChanged(100)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))

        // Schéma refusé : le lien n'est jamais annoncé par `onNavigationRequested`.
        viewModel.onProgressChanged(10)
        viewModel.onPageFinished("intent://scan/")
        viewModel.onProgressChanged(100)
        waitForAnnounce()
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
        assertThat(visited).isEmpty()
        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given a link clicked before the page has finished When the page finishes Then it is recorded and the link still shows as loading`() = runTest {
        val viewModel = viewModel(pageA)
        viewModel.onWebViewReady()
        viewModel.onProgressChanged(10)
        viewModel.commit(pageA)
        viewModel.onProgressChanged(60)
        viewModel.onNavigationRequested(siteB)

        viewModel.onPageFinished(pageA)

        assertThat(visited).containsExactly(pageA)
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)
        viewModel.onPageFinished(siteB) // réponse 204
        viewModel.onProgressChanged(100)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
    }

    @Test
    fun `Given a link followed then another one at once When the first is dropped by the engine Then only the second is recorded`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.onProgressChanged(10)

        viewModel.onNavigationRequested(siteC)
        viewModel.onPageFinished(siteB)
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)
        viewModel.display(siteC, canGoBack = true)

        assertThat(visited).containsExactly(siteC)
        assertThat(lastPages).containsExactly(siteC)
    }

    @Test
    fun `Given a slow link clicked twice When the engine drops the first request Then the link still loads and Back cancels it`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.onProgressChanged(10)

        viewModel.onNavigationRequested(siteB)
        viewModel.onPageFinished(siteB)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0.1f, isPageShown = true))
        viewModel.onBack(canGoBack = false)
        viewModel.assertCommands(BrowserCommand.Stop)
        viewModel.assertPageAIsCurrent()
    }

    @Test
    fun `Given a link waiting for its server When the page behind changes its own address Then the bar follows the page and the link still loads`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)

        viewModel.onUrlChanged("${pageA}photos", canGoBack = true, canGoForward = false)

        assertThat(viewModel.pageUrl.value).isEqualTo("${pageA}photos")
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)
    }

    @Test
    fun `Given a trusted certificate page When a link leads to another trusted certificate and is given up Then the first page keeps its badge`() = runTest {
        val nas = "https://nas.maison/"
        val viewModel = viewModel(nas)
        viewModel.onWebViewReady()
        viewModel.onUnverifiedCertificateAccepted(nas)
        viewModel.display(nas)

        viewModel.onNavigationRequested("https://box.maison/")
        viewModel.onUnverifiedCertificateAccepted("https://box.maison/")
        assertThat(viewModel.shownToolbar().insecurity).isEqualTo(PageInsecurity.UnverifiedCertificate)
        viewModel.onBack(canGoBack = false)

        assertThat(viewModel.shownToolbar().insecurity).isEqualTo(PageInsecurity.UnverifiedCertificate)
        assertThat(viewModel.shownToolbar().isSecure).isFalse()
    }

    // --- Adresse saisie : le voile recouvre la page

    @Test
    fun `Given an address typed over a page When it is waiting Then the loading screen and the bar name the new site whatever the page behind does`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onAddressChosen(siteB)

        viewModel.onProgressChanged(80)
        viewModel.onPageCommitVisible(pageA)
        viewModel.onUrlChanged("${pageA}photos", canGoBack = true, canGoForward = false)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("banque.fr", 0.8f, isPageShown = false))
        assertThat(viewModel.pageUrl.value).isEqualTo(siteB)
    }

    @Test
    fun `Given a slow first page When another address is opened and the first one is dropped Then only the second is recorded`() = runTest {
        val viewModel = viewModel(siteB)
        viewModel.onWebViewReady()
        viewModel.onProgressChanged(10)

        viewModel.onAddressChosen(siteC)
        viewModel.onPageFinished(siteB)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("france.tv", 0f))
        viewModel.display(siteC)

        assertThat(visited).containsExactly(siteC)
        assertThat(lastPages).containsExactly(siteC)
    }

    @Test
    fun `Given a slow page When the user opens the same address again Then the page already on its way is kept`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onAddressChosen(siteB)
        viewModel.onProgressChanged(10)

        viewModel.onAddressChosen(siteB)

        viewModel.assertCommands(BrowserCommand.Load(siteB))
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("banque.fr", 0.1f))
    }

    @Test
    fun `Given a typed address that redirects to a file When no page comes Then the previous page is shown again with its address`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onAddressChosen(siteB)
        viewModel.onProgressChanged(10)
        viewModel.onNavigationRequested("https://cdn.banque.fr/releve.pdf")
        assertThat(viewModel.pageUrl.value).isEqualTo(siteB)

        viewModel.onProgressChanged(100)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
    }

    @Test
    fun `Given a first address that gives no page When the engine stops Then an error screen shows instead of an empty page`() = runTest {
        val viewModel = viewModel(siteB)
        viewModel.onWebViewReady()
        viewModel.onProgressChanged(10)

        viewModel.onProgressChanged(100)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("banque.fr", LoadErrorCause.Unknown))
        assertThat(visited).isEmpty()
    }

    @Test
    fun `Given an anchor of the open page typed as an address When the engine jumps to it Then the page is loaded without waiting`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onAddressChosen("$pageA#aide")

        viewModel.onUrlChanged("$pageA#aide", canGoBack = true, canGoForward = false)
        viewModel.onPageFinished("$pageA#aide")

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        assertThat(viewModel.pageUrl.value).isEqualTo("$pageA#aide")
    }

    // --- Arrêter

    @Test
    fun `Given an address typed over a page When the user stops it Then the bar tells the truth about the page still shown`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onAddressChosen(siteB)
        viewModel.onProgressChanged(10)

        viewModel.onReloadOrStop()
        viewModel.onPageFinished(siteB)
        viewModel.onProgressChanged(100)

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.Stop)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
        assertThat(visited).isEmpty()
        assertThat(lastPages).isEmpty()
    }

    @Test
    fun `Given a first page not yet received When the user stops it Then an error screen offers to retry`() = runTest {
        val viewModel = viewModel(siteB)
        viewModel.onWebViewReady()

        viewModel.onReloadOrStop()
        viewModel.retry()

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.Stop, BrowserCommand.Load(siteB))
    }

    @Test
    fun `Given a page received but still loading When the user stops it Then this page stays with its address`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.commit(siteB, canGoBack = true)

        viewModel.onReloadOrStop()

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("banque.fr"))
        assertThat(viewModel.pageUrl.value).isEqualTo(siteB)
    }

    // --- Retour

    @Test
    fun `Given an address waiting over the first page When the user presses Back Then the load is cancelled and the browser stays on the page`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onAddressChosen(siteB)

        viewModel.onBack(canGoBack = false)

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.Stop)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
    }

    @Test
    fun `Given a link waiting over a page with history When the user presses Back twice Then the load is cancelled first and history goes back next`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onNavigationRequested(siteB)
        viewModel.onProgressChanged(10)

        viewModel.onBack(canGoBack = true)
        viewModel.assertPageAIsCurrent()
        viewModel.assertCommands(BrowserCommand.Stop)

        viewModel.onBack(canGoBack = true)
        viewModel.assertCommands(BrowserCommand.GoBack)
    }

    @Test
    fun `Given a slow previous page When the user presses Back again Then the browser goes back further instead of returning to the page left`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onBack(canGoBack = true)
        viewModel.onProgressChanged(10)
        waitForAnnounce()
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)

        viewModel.onBack(canGoBack = true)
        viewModel.onPageFinished("https://lent.fr/") // la page du premier Retour, abandonnée pour la suivante
        viewModel.onProgressChanged(10)
        waitForAnnounce()
        assertThat(viewModel.pageState.value).isInstanceOf(PageState.Loading::class.java)
        viewModel.onBack(canGoBack = true)

        viewModel.assertCommands(BrowserCommand.GoBack, BrowserCommand.GoBack, BrowserCommand.GoBack)
    }

    @Test
    fun `Given a slow previous page When the user follows a link of the page still shown Then Back cancels that link and keeps the page`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onBack(canGoBack = true)
        viewModel.onProgressChanged(10)
        waitForAnnounce()

        viewModel.onNavigationRequested(siteB)
        viewModel.onNavigationRequested(siteC, isRedirect = true)
        viewModel.onBack(canGoBack = true)

        viewModel.assertPageAIsCurrent()
        viewModel.assertCommands(BrowserCommand.GoBack, BrowserCommand.Stop)
    }

    @Test
    fun `Given an address waiting over a page with history When the user chooses Previous in the bar Then the page is shown again while the previous one loads`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onAddressChosen(siteB)

        viewModel.goBack()
        viewModel.onPageFinished(siteB)
        viewModel.onProgressChanged(10)

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.GoBack)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0.1f, isPageShown = true))
        viewModel.assertPageAIsCurrent()
    }

    @Test
    fun `Given an address waiting over a page reached by Back When the user chooses Next in the bar Then the page is shown again and Back cancels`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onUrlChanged(pageA, canGoBack = false, canGoForward = true)
        viewModel.onAddressChosen(siteB)

        viewModel.goForward()
        viewModel.onPageFinished(siteB)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0f, isPageShown = true))
        viewModel.assertPageAIsCurrent()
        viewModel.onBack(canGoBack = false)

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.GoForward, BrowserCommand.Stop)
    }

    @Test
    fun `Given a previous page reached at once on a single-page site When the user follows a link and presses Back Then the link is cancelled`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onBack(canGoBack = true)
        viewModel.onUrlChanged("${pageA}photos", canGoBack = true, canGoForward = true)
        viewModel.onNavigationRequested(siteB)

        viewModel.onBack(canGoBack = true)

        viewModel.assertCommands(BrowserCommand.GoBack, BrowserCommand.Stop)
    }

    @Test
    fun `Given a first page not yet received When the user presses Back Then the browser is left`() = runTest {
        val viewModel = viewModel(siteB)
        viewModel.onWebViewReady()

        viewModel.onBack(canGoBack = false)

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.Close)
    }

    @Test
    fun `Given a page received but still loading When the user presses Back Then the browser goes back to the previous page`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.commit(siteB, canGoBack = true)

        viewModel.onBack(canGoBack = true)

        viewModel.assertCommands(BrowserCommand.GoBack)
    }

    @Test
    fun `Given a failed page being retried When the user presses Back Then the loading screen names the previous page until it shows`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.onLoadError(WebLoadError(siteB, LoadErrorCause.Unreachable))
        viewModel.onUrlChanged(siteB, canGoBack = true, canGoForward = false)
        viewModel.retry()

        viewModel.onBack(canGoBack = true)
        viewModel.onPageFinished(siteB)
        viewModel.onProgressChanged(10)

        viewModel.assertCommands(BrowserCommand.Load(siteB), BrowserCommand.GoBack)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0.1f, isPageShown = false))
        viewModel.assertPageAIsCurrent()

        viewModel.display(pageA)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
    }

    @Test
    fun `Given an address typed over a failed page When the user presses Back and then stops Then an error screen offers the previous page again`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.onLoadError(WebLoadError(siteB, LoadErrorCause.Unreachable))
        viewModel.onUrlChanged(siteB, canGoBack = true, canGoForward = false)
        viewModel.onAddressChosen(siteC)
        viewModel.onBack(canGoBack = true)

        viewModel.onReloadOrStop()
        viewModel.retry()

        viewModel.assertCommands(
            BrowserCommand.Load(siteC), BrowserCommand.GoBack, BrowserCommand.Stop, BrowserCommand.Load(pageA),
        )
    }

    @Test
    fun `Given a page reached by Back that failed When it is retried and the user goes back further Then the page left ahead is not named`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onBack(canGoBack = true)
        viewModel.onLoadError(WebLoadError(siteB, LoadErrorCause.Unreachable))
        viewModel.onUrlChanged(siteB, canGoBack = true, canGoForward = true)
        viewModel.retry()

        viewModel.onBack(canGoBack = true)

        assertThat(viewModel.pageUrl.value).isEqualTo(siteB)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("banque.fr", 0f))
    }

    // --- Avertissement ouvert depuis un lien

    @Test
    fun `Given a link to a page with a warning When the warning shows Then the bar and Refresh are about that page and Back returns to the first one`() = runTest {
        val httpUrl = "http://neverssl.com/"
        val viewModel = pageAOnScreen()
        viewModel.onProgressChanged(10)
        viewModel.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, SecurityWarning.InsecureHttp(httpUrl, "neverssl.com")))

        assertThat(viewModel.shownToolbar().site).isEqualTo("neverssl.com")
        viewModel.openAddressInput()
        assertThat(viewModel.layers.value.addressInput?.initialText).isEqualTo(httpUrl)
        viewModel.closeAddressInput()
        viewModel.onReloadOrStop()
        assertThat((viewModel.pageState.value as PageState.Error).warning).isNotNull()

        viewModel.onBack(canGoBack = false)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
        viewModel.assertCommands()
    }

    @Test
    fun `Given a link waiting for its server When an http address is typed Then the link is stopped so that it never replaces the warning`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)

        viewModel.onAddressChosen("http://neverssl.com/")

        viewModel.assertCommands(BrowserCommand.Stop)
        assertThat((viewModel.pageState.value as PageState.Error).warning).isNotNull()
    }

    // --- Formulaire envoyé avant la fin de la page

    @Test
    fun `Given a form sent while its page still loads When the server is slow Then Back cancels it and keeps the page`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.commit(siteB, canGoBack = true)
        viewModel.onPageCommitVisible(siteB)

        viewModel.onFormSent()
        viewModel.onBack(canGoBack = true)

        viewModel.assertCommands(BrowserCommand.Stop)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("banque.fr"))
    }

    @Test
    fun `Given a form sent while its page still loads When an http address is typed Then the form never replaces the warning`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.commit(siteB, canGoBack = true)
        viewModel.onFormSent()

        viewModel.onAddressChosen("http://neverssl.com/")

        viewModel.assertCommands(BrowserCommand.Stop)
    }

    @Test
    fun `Given a form sent while its page still loads When the page ends then the answer comes Then both are recorded`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.commit(siteB)
        viewModel.onFormSent()

        viewModel.onPageFinished(siteB)
        viewModel.display(siteC, canGoBack = true)

        assertThat(visited).containsExactly(siteB, siteC).inOrder()
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("france.tv"))
    }

    @Test
    fun `Given a page still loading When the user goes back and it finishes meanwhile Then the slow previous page still shows as loading`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.commit(siteB, canGoBack = true)
        viewModel.onBack(canGoBack = true)

        viewModel.onProgressChanged(10)
        viewModel.onPageFinished(siteB)

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("banque.fr", 0.1f, isPageShown = true))
        assertThat(visited).containsExactly(siteB)

        viewModel.display(pageA)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
    }

    @Test
    fun `Given a page still loading left by Back When an http address is typed Then the previous page never replaces the warning`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.commit(siteB, canGoBack = true)
        viewModel.onBack(canGoBack = true)

        viewModel.onAddressChosen("http://neverssl.com/")

        viewModel.assertCommands(BrowserCommand.GoBack, BrowserCommand.Stop)
        assertThat((viewModel.pageState.value as PageState.Error).warning).isNotNull()
    }

    // --- Historique depuis un écran d'erreur ou d'avertissement

    @Test
    fun `Given a page that could not be reached When the user presses Back Then the loading screen names the previous page at once`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onNavigationRequested(siteB)
        viewModel.onLoadError(WebLoadError(siteB, LoadErrorCause.Unreachable))
        viewModel.onUrlChanged(siteB, canGoBack = true, canGoForward = false)

        viewModel.onBack(canGoBack = true)

        viewModel.assertCommands(BrowserCommand.GoBack)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loading("nas.maison", 0f))
        viewModel.assertPageAIsCurrent()

        viewModel.display(pageA)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
    }

    @Test
    fun `Given a previous page that fails too When the user came back from an error Then its own error shows`() = runTest {
        val viewModel = pageAOnScreen()
        viewModel.onLoadError(WebLoadError(siteB, LoadErrorCause.Unreachable))
        viewModel.onUrlChanged(siteB, canGoBack = true, canGoForward = false)
        viewModel.onBack(canGoBack = true)

        viewModel.onLoadError(WebLoadError(pageA, LoadErrorCause.Unreachable))

        assertThat(viewModel.pageState.value).isEqualTo(PageState.Error("nas.maison", LoadErrorCause.Unreachable))
    }

    @Test
    fun `Given a warning over a page When the user chooses Previous in the bar Then the page is shown while the previous one loads`() = runTest {
        val viewModel = pageAOnScreen(canGoBack = true)
        viewModel.onAddressChosen("http://neverssl.com/")
        viewModel.toggleWarningOptions()

        viewModel.goBack()

        viewModel.assertCommands(BrowserCommand.GoBack)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        viewModel.assertPageAIsCurrent()
        assertThat(viewModel.layers.value.isWarningOptionsOpen).isFalse()

        // Site monopage : la page précédente arrive sans nouveau document.
        viewModel.onUrlChanged("http://nas.maison/films", canGoBack = false, canGoForward = true)
        assertThat(viewModel.pageState.value).isEqualTo(PageState.Loaded("nas.maison"))
        assertThat(viewModel.pageUrl.value).isEqualTo("http://nas.maison/films")
    }
}
