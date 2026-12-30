package com.openctv.browser.features.browser.domain

import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SiteHost
import com.openctv.browser.core.security.WebAddress.withoutCredentials
import com.openctv.browser.core.webview.HttpAuthRequest
import com.openctv.browser.core.webview.LoadErrorCause
import com.openctv.browser.core.webview.NavigationDecision
import com.openctv.browser.core.webview.ProtectedMediaRequest
import com.openctv.browser.core.webview.RefusedContent
import com.openctv.browser.core.webview.WebLoadError
import com.openctv.browser.core.webview.WebNavigationPolicy
import com.openctv.browser.core.webview.WebPageListener
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * La page ouverte et sa navigation : ce que le moteur annonce ([WebPageListener]) et ce que l'utilisateur demande (ouvrir,
 * reculer, arrêter, réessayer) deviennent l'adresse, l'état et l'historique que l'écran affiche. Tout tient dans une classe
 * parce qu'un événement du moteur ne se comprend qu'avec le reste : navigation en attente, page validée, page en échec,
 * moteur mort. Kotlin pur, thread principal.
 *
 * Elle ignore les touches et les surcouches, qui restent au ViewModel. Ses effets partent aussitôt, dans l'ordre : [send] (ordre
 * à la vue), [notices] (message bref), [pageQuestions] (fin des demandes de la page) et [closeWarningOptions] (l'avertissement
 * n'est plus affiché, ses options avancées se replient).
 */
class PageSession(
    initialUrl: String,
    private val scope: CoroutineScope,
    /** Page à mémoriser pour « Reprendre la dernière page », cf. [LastPageRecorder]. */
    onPageVisited: (String) -> Unit,
    /** Exceptions de sécurité accordées (HTTP, certificat) : décident d'avertir ou d'afficher la page. */
    private val securityExceptions: SecurityExceptionsContract,
    /** Historique : reçoit chaque page principale réellement affichée (jamais un avertissement ni une erreur). */
    private val pageVisits: PageVisitsContract,
    private val pageQuestions: PageQuestions,
    private val notices: TimedMessage<BrowserNotice>,
    private val closeWarningOptions: () -> Unit,
    private val send: (BrowserCommand) -> Unit,
) : WebPageListener {
    private val _pageUrl = MutableStateFlow(withoutCredentials(initialUrl))

    /**
     * Adresse dont parle l'écran : la page visible, suivie aussi dans les applications monopage ([onUrlChanged]), ou celle
     * qui la recouvre (voile de chargement, erreur, avertissement). Un lien suivi n'y change rien tant que le moteur ne l'a
     * pas validé. Cadenas, favori, zoom et mode de navigation en découlent. Jamais d'identifiants : elle s'affiche et s'écrit.
     */
    val pageUrl: StateFlow<String> = _pageUrl.asStateFlow()

    private val _canGoBack = MutableStateFlow(false)
    val canGoBack: StateFlow<Boolean> = _canGoBack.asStateFlow()
    private val _canGoForward = MutableStateFlow(false)
    val canGoForward: StateFlow<Boolean> = _canGoForward.asStateFlow()

    /**
     * Hôtes acceptés malgré un certificat invalide (exception accordée) : celui de la page affichée et, tant qu'elle
     * attend le serveur, celui de la page demandée. La barre ne signale que celui de [pageUrl].
     */
    private val _unverifiedCertificateHosts = MutableStateFlow<Set<String>>(emptySet())
    val unverifiedCertificateHosts: StateFlow<Set<String>> = _unverifiedCertificateHosts.asStateFlow()

    /** Dernier hôte pour lequel un message « page non sécurisée » a été montré : un seul message par site visité. */
    private var announcedInsecureHost: String? = null

    /** Dernière adresse entrée dans l'historique de la WebView ([onUrlChanged]) : la page qu'elle affiche vraiment. */
    private var committedUrl: String? = null

    /**
     * [committedUrl] n'a rien à montrer : entrée dans l'historique en échec (page d'erreur du moteur), ou simple étape vers une
     * page protégée que l'utilisateur n'a pas ouverte ([leaveProtectedPage]).
     */
    private var isCommittedPageEmpty = false

    /** Page où mène Retour depuis la page en échec ([isCommittedPageEmpty]), pour la nommer ; `null` = inconnue. */
    private var urlBehindFailure: String? = null

    /** Page que la WebView affiche vraiment et qu'on peut rendre à l'utilisateur sans la recharger ; `null` = aucune. */
    private val intactPageUrl: String? get() = committedUrl.takeUnless { isCommittedPageEmpty }

    /** Navigation demandée, pas encore validée par le moteur ; `null` = aucune. Affichée si [_pageState] est `Loading`. */
    private var pendingNavigation: PendingNavigation? = null

    /**
     * L'écran d'erreur affiché remplace une navigation que le moteur a abandonnée sans dire pourquoi ([onContentRefused]).
     * Significatif en [PageState.Error] seulement.
     */
    private var isAbandonedWithoutPage = false
    private var announceJob: Job? = null
    private var relaunchJob: Job? = null

    private val lastPage = LastPageRecorder(scope, onPageVisited)

    /** Titre de la page en cours de chargement ou affichée ; vide tant que la page n'en a pas donné. */
    private var pageTitle: String = ""

    /** Page affichée déjà enregistrée dans l'historique : un titre tardif la complète. `null` = rien d'enregistré. */
    private var recordedUrl: String? = null

    /** L'historique a été effacé pendant que cette page est ouverte ([forgetOpenPage]) : elle n'y revient pas d'elle-même. */
    private var isPageForgotten = false

    /** Adresse de la page en échec affichée par l'écran d'erreur (significative en [PageState.Error] seulement). */
    private var failedUrl: String = _pageUrl.value

    private val _webViewGeneration = MutableStateFlow(0)

    /** Change quand la WebView doit être remplacée ([onRendererGone]) : la vue en crée une neuve, puis [onWebViewReady]. */
    val webViewGeneration: StateFlow<Int> = _webViewGeneration.asStateFlow()

    /** La WebView est morte et sa remplaçante n'est pas encore là : aucun ordre ne lui est envoyé. */
    private var isWebViewLost = false

    /**
     * Page que recouvrait un écran d'erreur ou d'avertissement quand sa WebView a été remplacée (moteur mort, activité
     * recréée). La neuve ne la contient pas : Retour depuis l'avertissement la recharge, au lieu de la ré-afficher.
     */
    private var lostPageUrl: String? = null

    /** L'app est en pause ou en arrière-plan, ou vient d'en revenir : une mort du moteur annoncée maintenant date de là. */
    private var mayHaveDiedOffScreen = false
    private var offScreenLossJob: Job? = null

    private val pageTextFocus = PageTextFocus()

    private val _pageState = MutableStateFlow(freshStateFor(_pageUrl.value))
    val pageState: StateFlow<PageState> = _pageState.asStateFlow()

    /** Une page est affichée, pas un écran d'erreur ou d'avertissement. */
    val isPageDisplayed: Boolean
        get() = _pageState.value !is PageState.Error

    /** La page que la WebView affiche n'a pas fini de charger, même si une autre navigation a été demandée depuis. */
    private val isShownPageLoading: Boolean
        get() = pendingNavigation?.isShownPageLoading ?: (_pageState.value is PageState.Loading && committedUrl != null)

    /** Titre de la page que la WebView affiche ; vide si [pageUrl] est une adresse en attente ou en échec qui la recouvre. */
    val shownTitle: String get() = if (_pageUrl.value == intactPageUrl) pageTitle else ""

    /**
     * Une WebView vierge vient d'être créée (ouverture de l'écran, ou recréation de l'activité alors
     * que le ViewModel survit) : elle charge la page courante. Sauf si l'écran affiché attend un geste de
     * l'utilisateur : page arrêtée (elle ne revient que sur Réessayer, sinon une page trop lourde tournerait en
     * boucle), ou erreur / avertissement sous lequel la WebView a été remplacée ([onRendererGone]).
     */
    fun onWebViewReady() {
        val isReplacement = isWebViewLost
        isWebViewLost = false
        forgetHistory()
        val error = _pageState.value as? PageState.Error
        val isAwaitingUser = error != null && (isReplacement || error.cause == LoadErrorCause.RendererGone)
        if (!isAwaitingUser) load(_pageUrl.value)
    }

    /** Page, historique et navigation en attente vivent dans la WebView : une WebView neuve n'en a pas. */
    private fun forgetHistory() {
        pageQuestions.closeAll()
        if (!isPageDisplayed) lostPageUrl = intactPageUrl ?: lostPageUrl
        committedUrl = null
        isCommittedPageEmpty = false
        urlBehindFailure = null
        pendingNavigation = null
        _canGoBack.value = false
        _canGoForward.value = false
    }

    /** L'app passe en pause (Accueil, panneau du système par-dessus) : Android peut dès lors reprendre la RAM de la page. */
    fun onScreenHidden() {
        lastPage.flush()
        offScreenLossJob?.cancel()
        mayHaveDiedOffScreen = true
    }

    /**
     * L'app a repris la main. Une app gelée en arrière-plan n'apprend la mort du moteur qu'à son réveil, juste après ce
     * moment : elle compte encore comme hors écran pendant [OFF_SCREEN_LOSS_GRACE].
     */
    fun onScreenShown() {
        offScreenLossJob?.cancel()
        offScreenLossJob = scope.launch {
            delay(OFF_SCREEN_LOSS_GRACE)
            mayHaveDiedOffScreen = false
        }
    }

    /**
     * Le moteur de rendu est mort : la WebView est remplacée. Ce que voit l'utilisateur dépend de ce qu'il regardait :
     * - un écran d'erreur ou d'avertissement : il reste, avec son Retour ([lostPageUrl]) ;
     * - autre chose que l'app (RAM reprise en pause ou en arrière-plan) : la page se recharge d'elle-même, une seule fois ;
     * - la page : écran d'erreur, et elle ne revient que sur Réessayer.
     */
    override fun onRendererGone() {
        val isErrorShown = !isPageDisplayed
        val isOffScreenLoss = mayHaveDiedOffScreen
        mayHaveDiedOffScreen = false
        isWebViewLost = true
        forgetHistory()
        when {
            isErrorShown -> Unit
            isOffScreenLoss -> load(_pageUrl.value)
            else -> onLoadError(WebLoadError(_pageUrl.value, LoadErrorCause.RendererGone))
        }
        _webViewGeneration.update { it + 1 }
    }

    fun retry() = load(_pageUrl.value)

    /**
     * Chemin de toute adresse ouverte par l'app : `loadUrl` contourne `shouldOverrideUrlLoading`, la politique est donc appliquée
     * ici ([freshStateFor]), comme dans [relaunchLink].
     */
    fun load(address: String) {
        // Ancienne entrée de l'historique ou ancien favori : le panneau de connexion redemandera le mot de passe.
        val url = withoutCredentials(address)
        // Déjà demandée (favori appelé deux fois) : la redemander annulerait la première, dont la fin tromperait l'écran.
        if (pendingNavigation?.url == url && _pageState.value.isVeiled) return
        pageQuestions.closeAll()
        pageQuestions.forgetRefusals()
        val state = freshStateFor(url)
        val isAllowed = state is PageState.Loading
        // WebView en cours de remplacement : c'est la neuve qui chargera la page ([onWebViewReady]).
        val isSent = isAllowed && !isWebViewLost
        // Rien ne remplace dans le moteur la navigation en attente : sans arrêt, sa page chasserait l'avertissement.
        if (!isAllowed && pendingNavigation != null) send(BrowserCommand.Stop)
        pendingNavigation = if (isSent) PendingNavigation(url, isShownPageLoading) else null
        isAbandonedWithoutPage = false
        _pageUrl.value = url
        failedUrl = url
        closeWarningOptions()
        if (!isAllowed) pageTextFocus.onPageCovered()
        _pageState.value = state
        if (isSent) send(BrowserCommand.Load(url))
    }

    private fun freshStateFor(url: String): PageState {
        val site = siteLabelOf(url)
        return when (val decision = WebNavigationPolicy.navigationOf(url, isMainFrame = true, securityExceptions)) {
            NavigationDecision.Allow -> PageState.Loading(site, progress = 0f)
            NavigationDecision.Refuse -> PageState.Error(site, LoadErrorCause.Unknown)
            is NavigationDecision.WarnHttp -> PageState.Error(site, LoadErrorCause.Unknown, decision.warningFor(url))
        }
    }

    /** Page rendue par Retour depuis un écran d'erreur : intacte dans la WebView, ou à recharger ([lostPageUrl]). */
    private val urlUnderError: String? get() = intactPageUrl ?: lostPageUrl

    /**
     * Ce que l'écran d'erreur recouvre : la dernière page entrée dans l'historique ([urlUnderError]) n'est pas celle
     * en échec (ex. certificat refusé, schéma interdit), la WebView l'affiche donc toujours dessous ([backAction]).
     */
    val pageUnderError: PageUnderError
        get() {
            val error = _pageState.value as? PageState.Error ?: return PageUnderError.None
            val shownPageUrl = urlUnderError
            val isPreviousPageBehind = shownPageUrl != null && shownPageUrl != failedUrl
            return when {
                !isPreviousPageBehind -> PageUnderError.None
                error.warning != null -> PageUnderError.BehindSecurityWarning
                else -> PageUnderError.BehindLoadError
            }
        }

    /**
     * L'écran d'erreur se retire : la page que la WebView n'a jamais quittée redevient visible, sans rechargement.
     * Si son moteur est mort entre-temps ([lostPageUrl]), elle est rechargée.
     */
    fun showPreviousPage() {
        val url = urlUnderError ?: return
        val isPageLost = committedUrl == null
        if (isPageLost) return load(url)
        uncoverPage(url)
    }

    private fun uncoverPage(url: String) {
        closeWarningOptions()
        _pageUrl.value = url
        _pageState.value = PageState.Loaded(siteLabelOf(url))
    }

    /**
     * Une navigation attend le serveur au-dessus d'une page intacte : Retour l'annule. Sauf si elle vient elle-même d'un
     * Retour : l'utilisateur qui insiste veut reculer encore, pas revenir sur la page qu'il quitte.
     */
    val isNavigationCancelable: Boolean
        get() {
            val state = _pageState.value as? PageState.Loading ?: return false
            val pending = pendingNavigation ?: return false
            val isPageBehind = state.isPageShown || intactPageUrl != null
            return isPageBehind && !pending.isGoingBack
        }

    /** Arrêter ou Retour pendant une navigation en attente. */
    fun cancelNavigation() {
        send(BrowserCommand.Stop)
        abandonNavigation()
    }

    /**
     * La navigation en attente n'aboutira pas : la page que la WebView n'a jamais quittée redevient la page courante, avec
     * son adresse. S'il n'y en a pas (première page, page en échec), un écran d'erreur remplace la WebView vide.
     */
    private fun abandonNavigation(cause: LoadErrorCause = LoadErrorCause.Unknown) {
        val isPageShown = (_pageState.value as? PageState.Loading)?.isPageShown == true
        val shownUrl = if (isPageShown) _pageUrl.value else intactPageUrl
        pendingNavigation = null
        pageQuestions.onNavigationAbandoned()
        if (shownUrl == null) {
            onLoadError(WebLoadError(_pageUrl.value, cause))
            isAbandonedWithoutPage = cause == LoadErrorCause.Unknown
            return
        }
        _pageUrl.value = shownUrl
        _pageState.value = PageState.Loaded(siteLabelOf(shownUrl))
    }

    /** Bouton Précédent de la barre. */
    fun goBack() {
        if (_canGoBack.value) goBackInHistory()
    }

    fun goForward() {
        if (!_canGoForward.value) return
        awaitHistoryPage(isGoingBack = false)
        send(BrowserCommand.GoForward)
    }

    fun goBackInHistory() {
        awaitHistoryPage(isGoingBack = true)
        send(BrowserCommand.GoBack)
    }

    /** Précédent, Suivant ou Retour : cette attente remplace celle en cours, dont la fin n'aura plus rien à dire à l'écran. */
    private fun awaitHistoryPage(isGoingBack: Boolean) {
        // Page validée qui charge encore : c'est elle qui se termine ou est remplacée, il n'y a pas d'autre attente à suivre.
        val isNothingAwaited = pendingNavigation == null && _pageState.value is PageState.Loading
        if (isNothingAwaited) return
        pendingNavigation = PendingNavigation(isShownPageLoading = isShownPageLoading, isGoingBack = isGoingBack)
        if (!isPageDisplayed) leaveErrorScreen()
        if (_pageState.value.isVeiled) dropRequestedAddress(isGoingBack)
    }

    /**
     * L'écran d'erreur ou d'avertissement est quitté pour une autre page de l'historique : resté tel quel jusqu'à sa réponse, il
     * laisserait croire que la touche n'a rien fait. La page intacte qu'il recouvrait revient ; sans elle, le voile.
     */
    private fun leaveErrorScreen() {
        val url = intactPageUrl
        if (url != null) return uncoverPage(url)
        closeWarningOptions()
        _pageState.value = PageState.Loading(siteLabelOf(_pageUrl.value), progress = 0f)
    }

    /**
     * L'adresse sous le voile n'est plus demandée : l'écran parle de la page que la WebView affiche encore ou, si elle est en
     * échec, de celle que Retour recharge, toujours sous le voile.
     */
    private fun dropRequestedAddress(isGoingBack: Boolean) {
        val shownUrl = intactPageUrl
        val url = shownUrl ?: urlBehindFailure.takeIf { isGoingBack } ?: return
        _pageUrl.value = url
        _pageState.value = PageState.Loading(siteLabelOf(url), progress = 0f, isPageShown = shownUrl != null)
    }

    /**
     * Actualiser ou, pendant le chargement, Arrêter : la page déjà validée reste telle quelle ; une navigation encore en
     * attente rend la page d'avant ([cancelNavigation]). Un rechargement laisse le moteur l'annoncer (la page reste
     * visible sous la barre de progression) ; après une erreur, on recharge l'adresse via [retry] puisque la WebView
     * n'affiche pas de vraie page.
     */
    fun onReloadOrStop() {
        when (val state = _pageState.value) {
            is PageState.Loading -> {
                if (pendingNavigation != null) return cancelNavigation()
                send(BrowserCommand.Stop)
                // Selon ce qu'il restait à charger, le moteur n'annonce pas toujours la fin : on clôt le chargement ici.
                _pageState.value = PageState.Loaded(state.site)
            }
            is PageState.Error -> retry()
            is PageState.Loaded -> {
                pageQuestions.forgetRefusals()
                send(BrowserCommand.Reload)
            }
        }
    }

    /**
     * « Afficher la page » / « Continuer malgré tout » : accorde l'exception de l'avertissement affiché (hôte, et
     * empreinte du certificat pour un certificat) pour la session, ou sur la TV si [isRemembered], puis recharge la
     * page. Sans exception descriptible (hôte ou certificat illisible), rien n'est accordé.
     */
    fun continueDespiteWarning(isRemembered: Boolean) {
        val warning = (_pageState.value as? PageState.Error)?.warning ?: return
        val exception = warning.exception ?: return
        scope.launch {
            val result = securityExceptions.allow(exception, isRemembered)
            if (result is Resource.Error) {
                // Le message d'échec ne doit pas être remplacé par « page non sécurisée » : le site est déjà annoncé.
                announcedInsecureHost = exception.host
                notices.show(BrowserNotice.SecurityExceptionNotSaved)
            }
            load(warning.url)
        }
    }

    /**
     * Lien suivi, ou redirection d'une navigation déjà en attente : la progression s'affiche tout de suite, au-dessus de la
     * page encore visible. Son adresse et son cadenas ne changent qu'à la validation ([onPageStarted]). Un nouveau lien
     * remplace l'attente en cours : suivi pendant un Retour lent, il s'annule comme tout lien ([PendingNavigation.isGoingBack]).
     */
    override fun onNavigationRequested(url: String, isRedirect: Boolean, hasGesture: Boolean) {
        val state = _pageState.value
        // Page qui navigue d'elle-même sous une erreur ou un avertissement : l'écran ne parle pas d'elle.
        if (state is PageState.Error) return
        val pending = pendingNavigation ?: PendingNavigation(isShownPageLoading = isShownPageLoading)
        pendingNavigation = pending.leadingTo(url, isRedirect, hasGesture)
        showLoadingOverPage()
    }

    private fun showLoadingOverPage(progress: Int = 0) {
        val page = _pageState.value as? PageState.Loaded ?: return
        _pageState.value = PageState.Loading(page.site, progress / 100f, isPageShown = true)
    }

    override fun onPageStarted(url: String) {
        pageQuestions.onNewPage()
        // Page de l'historique arrivée sous un avertissement : il n'est plus affiché, ses options non plus.
        closeWarningOptions()
        pendingNavigation = null
        pageTextFocus.onPageInteraction()
        pageTitle = ""
        recordedUrl = null
        isPageForgotten = false
        if (isSameAddress(url, _pageUrl.value)) onAdBlockRefresh(PageRefresh.Done)
        _pageUrl.value = url
        val host = SiteHost.of(url)
        _unverifiedCertificateHosts.update { hosts -> hosts.filter { it == host }.toSet() }
        if (host != announcedInsecureHost) announcedInsecureHost = null
        announceInsecureHttp(url, host)
        val isPageShown = when (val state = _pageState.value) {
            is PageState.Loaded -> true
            is PageState.Loading -> state.isPageShown
            is PageState.Error -> false
        }
        _pageState.value = PageState.Loading(siteLabelOf(url), progress = 0f, isPageShown = isPageShown)
    }

    override fun onUrlChanged(url: String, canGoBack: Boolean, canGoForward: Boolean) {
        val state = _pageState.value
        val pending = pendingNavigation
        val isOtherPage = url != _pageUrl.value && url != committedUrl
        val isOtherAddressAwaited = pending != null && committedUrl != null && !isSameAddress(url, pending.url)
        val isPageCovered = state is PageState.Error || (state.isVeiled && isOtherAddressAwaited)
        val isNewAddress = url != recordedUrl
        val previousUrl = committedUrl
        committedUrl = url
        isCommittedPageEmpty = state is PageState.Error && isSameAddress(url, failedUrl)
        urlBehindFailure = when {
            !isCommittedPageEmpty -> null
            // Réessayée, encore en échec : elle garde sa place dans l'historique.
            isSameAddress(url, previousUrl) -> urlBehindFailure
            // Atteinte par Retour : la page quittée est devant elle, pas derrière.
            canGoForward -> null
            else -> previousUrl
        }
        lostPageUrl = null
        if (isOtherPage) isPageForgotten = false
        _canGoBack.value = canGoBack
        _canGoForward.value = canGoForward
        // Page recouverte (erreur, voile d'une autre adresse) qui change d'adresse d'elle-même : l'écran ne parle pas d'elle.
        if (isPageCovered) {
            if (isNewAddress) recordedUrl = null
            return
        }
        _pageUrl.value = url
        // Validée sans nouveau document (ancre, page précédente d'un site monopage). Sinon un lien attend toujours sa réponse.
        val isValidated = state.isVeiled || state is PageState.Loaded
        if (isValidated) pendingNavigation = null
        // Navigation interne d'une page déjà affichée (`pushState`, YouTube…) : pas de nouveau chargement, donc pas
        // d'onPageFinished. Un chargement en cours sera enregistré à sa fin ; une erreur ou un avertissement, jamais.
        val isShownPageLoaded = state is PageState.Loaded || pendingNavigation?.isShownPageLoading == false
        if (isShownPageLoaded && isNewAddress && !isPageForgotten) {
            lastPage.onAddressChanged(url)
            recordVisit(url)
        }
        // L'adresse est validée par le moteur : la page courante est celle de la navigation (cache, redirection,
        // même adresse), il n'y a plus de raison de la masquer si `onPageCommitVisible` n'est pas venu.
        _pageState.update { it.revealedByCommit() }
    }

    /**
     * Le moteur annonce sa progression dès qu'il demande une page au serveur, y compris pour ce qui ne passe pas par
     * [onNavigationRequested] (Précédent, Actualiser, formulaire). Tant qu'une navigation attend, il n'annonce 100 % que
     * si elle s'arrête sans page.
     */
    override fun onProgressChanged(progress: Int) {
        if (pendingNavigation?.isStaleEnd(progress) == true) return
        val isOver = progress >= 100
        when (val state = _pageState.value) {
            is PageState.Loaded -> if (isOver) pendingNavigation = null else announceLoading(progress)
            is PageState.Loading -> when {
                pendingNavigation == null -> _pageState.value = state.withProgress(progress)
                isOver -> abandonNavigation()
                // La page validée est toujours celle d'avant : sa progression ne lève jamais le voile d'une autre adresse.
                else -> _pageState.value = state.copy(progress = state.withProgress(progress).progress)
            }
            is PageState.Error -> Unit
        }
    }

    /**
     * Une page chargée se remet à travailler : navigation, ou simple changement d'adresse d'un site monopage, qui annonce
     * 10 % puis 100 % aussitôt. Sans [ANNOUNCE_DELAY], la barre clignoterait et l'interface masquée reviendrait à chacun.
     */
    private fun announceLoading(progress: Int) {
        val isAlreadyAwaited = pendingNavigation != null && announceJob?.isActive == true
        if (isAlreadyAwaited) return
        pendingNavigation = pendingNavigation ?: PendingNavigation()
        announceJob?.cancel()
        announceJob = scope.launch {
            delay(ANNOUNCE_DELAY)
            if (pendingNavigation != null) showLoadingOverPage(progress)
        }
    }

    /**
     * Premier rendu visible : le voile de chargement se retire, la progression continue jusqu'à [onPageFinished].
     * Seul un chargement validé est concerné : un avertissement ou une erreur (page HTTP / certificat refusés)
     * n'a rien de visible à révéler, et le voile n'est jamais retiré sous eux. Tant que la navigation attend, le rendu
     * annoncé est celui de la page d'avant.
     */
    override fun onPageCommitVisible(url: String) {
        val state = _pageState.value
        val isAwaitingPage = pendingNavigation != null
        if (state is PageState.Loading && !isAwaitingPage) {
            _pageState.value = state.copy(isPageShown = true)
        }
    }

    /**
     * Chromium « termine » aussi une adresse qu'il abandonne (remplacée par une autre, arrêtée, réponse sans page) : seule
     * la fin de la page que la WebView affiche en fait une page chargée et l'enregistre. Celle d'une navigation en attente
     * n'y met pas fin : elle peut venir de la demande qu'elle a remplacée (double OK). L'abandon se lit à 100 %.
     */
    override fun onPageFinished(url: String) {
        val state = _pageState.value
        // Après une erreur, WebView termine quand même « la page » (sa page d'erreur interne). La page intacte dessous, elle, a
        // bien été vue : Retour la rendra sans la recharger, donc sans autre occasion de l'enregistrer.
        if (state is PageState.Error) {
            if (isSameAddress(url, intactPageUrl)) recordLoadedPage(url)
            return
        }
        val pending = pendingNavigation.takeIf { state is PageState.Loading }
        when {
            pending == null -> if (isSameAddress(url, _pageUrl.value)) {
                _pageState.value = PageState.Loaded(siteLabelOf(url))
                recordLoadedPage(url)
            }
            pending.isEndOfShownPage(url, committedUrl) -> {
                pendingNavigation = pending.copy(isShownPageLoading = false)
                recordLoadedPage(url)
            }
        }
    }

    private fun recordLoadedPage(url: String) {
        if (isPageForgotten) return
        lastPage.onPageLoaded(url)
        recordVisit(url)
    }

    override fun onTitleChanged(title: String) {
        // Titre répété par la page : rien de neuf à écrire.
        if (title == pageTitle) return
        pageTitle = title
        // Titre arrivé après la fin du chargement : il complète la visite déjà enregistrée.
        recordedUrl?.let(::recordVisit)
    }

    /** Enregistre la page affichée (écriture hors thread principal, échec sans conséquence pour la navigation). */
    private fun recordVisit(url: String) {
        if (isPageForgotten) return
        recordedUrl = url
        val title = pageTitle
        scope.launch { pageVisits.recordVisit(url, title) }
    }

    override fun onLoadError(error: WebLoadError) {
        pageQuestions.closeAll()
        isAbandonedWithoutPage = false
        recordedUrl = null
        pendingNavigation = null
        failedUrl = error.url ?: _pageUrl.value
        if (isSameAddress(failedUrl, committedUrl)) isCommittedPageEmpty = true
        // L'écran parle de la page en échec : la barre, Actualiser et le menu aussi. Retour rend l'adresse de la page dessous.
        _pageUrl.value = failedUrl
        closeWarningOptions()
        pageTextFocus.onPageCovered()
        _pageState.value = PageState.Error(siteLabelOf(failedUrl), error.cause, error.warning)
    }

    /**
     * Fichier ou lien vers une autre application : la page affichée reste, un message bref l'explique. L'écran d'erreur ne
     * sert que si aucune page n'est là pour revenir (adresse ouverte directement). Une page qui tente seule d'ouvrir une
     * application, sans geste de l'utilisateur, ne dit rien.
     */
    override fun onContentRefused(content: RefusedContent, hasGesture: Boolean) {
        // Le moteur a pu annoncer l'arrêt (100 %) avant sa cause : l'écran d'erreur déjà affiché dit alors pourquoi.
        if (isAbandonedWithoutPage && !isPageDisplayed) return onLoadError(WebLoadError(_pageUrl.value, content.errorCause))
        val isAddressAwaited = pendingNavigation != null && _pageState.value.isVeiled
        val isExpectedByUser = isAddressAwaited || hasGesture
        if (!isPageDisplayed || !isExpectedByUser) return
        if (pendingNavigation != null) abandonNavigation(content.errorCause)
        if (isPageDisplayed) notices.show(BrowserNotice.ContentRefused(content))
    }

    /**
     * La page n'a pas bougé, mais une navigation en attente est perdue : le moteur l'a remplacée par le pop-up avant de demander.
     * Un lien est relancé, une seule fois ; le reste (adresse saisie, formulaire, Retour) laisse la place à la page d'avant. Rien
     * à dire sous un écran d'erreur.
     */
    override fun onAdPopupRefused(url: String) {
        if (!isPageDisplayed) return
        val isLinkRelaunched = relaunchLink()
        if (!isLinkRelaunched && pendingNavigation != null) abandonNavigation()
        if (isPageDisplayed) notices.show(BrowserNotice.AdPopupRefused(siteLabelOf(url)))
    }

    /**
     * Redemande au moteur le lien qu'il a perdu, sans voile ni remise à zéro : pour l'utilisateur, son clic suit son cours. Après
     * [RELAUNCH_DELAY] seulement : le même clic mène peut-être ailleurs (autre lien, formulaire), et la relance l'annulerait.
     */
    private fun relaunchLink(): Boolean {
        val pending = pendingNavigation ?: return false
        // Pas encore repartie : ce nouveau pop-up ne lui a rien fait perdre.
        if (pending.relaunch == Relaunch.Requested) return true
        val url = pending.urlToRelaunch ?: return false
        val isAllowed = freshStateFor(url) is PageState.Loading
        if (!isAllowed) return false
        pageQuestions.onNavigationAbandoned()
        pendingNavigation = pending.copy(relaunch = Relaunch.Requested)
        relaunchJob?.cancel()
        relaunchJob = scope.launch {
            delay(RELAUNCH_DELAY)
            send(BrowserCommand.Load(url, isRelaunch = true))
        }
        return true
    }

    /**
     * La vue va exécuter [command], donné un instant plus tôt. `false` si elle ne le doit plus : relance d'un lien que l'utilisateur
     * n'attend plus (autre lien, formulaire, Retour) et qui annulerait la suite de son clic.
     */
    fun onCommandDue(command: BrowserCommand): Boolean {
        val isRelaunch = command is BrowserCommand.Load && command.isRelaunch
        if (!isRelaunch) return true
        val pending = pendingNavigation?.takeIf { it.relaunch == Relaunch.Requested && it.url == command.url } ?: return false
        pendingNavigation = pending.copy(relaunch = Relaunch.Sent)
        return true
    }

    /** Envoyé d'une page finie, un formulaire s'annonce par sa progression ; d'une page qui charge encore, seulement ici. */
    override fun onFormSent() {
        val isSentWhileLoading = pendingNavigation == null && isShownPageLoading
        pendingNavigation = if (isSentWhileLoading) PendingNavigation(isShownPageLoading = true) else pendingNavigation?.replacedByForm()
    }

    override fun onUnverifiedCertificateAccepted(url: String) {
        val host = SiteHost.of(url) ?: return
        _unverifiedCertificateHosts.update { it + host }
        if (host != announcedInsecureHost) {
            announcedInsecureHost = host
            notices.show(BrowserNotice.UnverifiedCertificateShown)
        }
    }

    /** Un seul message « non sécurisé » par site : une page HTTP affichée par exception le dit à l'ouverture. */
    private fun announceInsecureHttp(url: String, host: String?) {
        val isInsecure = url.trim().startsWith("http://", ignoreCase = true)
        if (!isInsecure) return
        if (host == null || host == announcedInsecureHost) return
        announcedInsecureHost = host
        notices.show(BrowserNotice.InsecureHttpShown)
    }

    override fun onProtectedMediaRequested(request: ProtectedMediaRequest) {
        val isOtherPageAwaited = pendingNavigation != null && _pageState.value.isVeiled
        pageQuestions.askProtectedMedia(request, _pageUrl.value, isPageVisible = isPageDisplayed && !isOtherPageAwaited)
    }

    override fun onProtectedMediaWithdrawn(request: ProtectedMediaRequest) = pageQuestions.onWithdrawn(request)

    override fun onHttpAuthRequested(request: HttpAuthRequest) = pageQuestions.askSignIn(request, isPageVisible = isPageDisplayed)

    /**
     * Sans son mot de passe, la page demandée laisse la place à celle d'avant. Sauf si celle-ci y menait d'elle-même, sans clic :
     * la page d'accueil d'une box, qui ne fait que rediriger, est blanche. L'écran d'erreur la remplace, et Retour la saute.
     */
    fun leaveProtectedPage() {
        val urlOpenedByPage = pendingNavigation?.takeIf { it.origin == NavigationOrigin.Page }?.url
        if (urlOpenedByPage == null) return abandonNavigation(LoadErrorCause.PasswordRequired)
        isCommittedPageEmpty = true
        onLoadError(WebLoadError(urlOpenedByPage, LoadErrorCause.PasswordRequired))
    }

    /**
     * Le bloqueur vient d'être coupé ou remis pour le site ([isEnabled]). La page garde ce qui y a été bloqué ou masqué : elle
     * est rechargée, et un message dit ce qui est fait, à mesure que ça l'est ([onAdBlockRefresh]).
     */
    fun onAdBlockChanged(isEnabled: Boolean) {
        // Adresse en attente sous son voile : elle arrivera avec le nouveau réglage, et recharger rendrait la page d'avant.
        val isPageStillAwaited = _pageState.value.isVeiled && pendingNavigation != null
        val isPageToRefresh = isPageDisplayed && !isPageStillAwaited
        val refresh = if (isPageToRefresh) PageRefresh.Requested else PageRefresh.None
        notices.show(BrowserNotice.AdBlockChanged(isEnabled, siteLabelOf(_pageUrl.value), refresh))
        when {
            isPageToRefresh -> send(BrowserCommand.Reload)
            !isPageDisplayed -> retry()
        }
    }

    /**
     * L'actualisation demandée par le bloqueur a abouti, ou est refusée : son message le dit. `false` s'il n'en attend aucune
     * (Actualiser), ou s'est déjà effacé.
     */
    private fun onAdBlockRefresh(result: PageRefresh): Boolean {
        val change = notices.current.value as? BrowserNotice.AdBlockChanged
        if (change?.refresh != PageRefresh.Requested) return false
        notices.show(change.copy(refresh = result))
        return true
    }

    /** Actualiser et le bloqueur demandent le même rechargement ; seul le moteur sait que la page vient d'un formulaire. */
    override fun onFormResubmissionRefused() {
        val isSaidByAdBlock = onAdBlockRefresh(PageRefresh.RefusedForForm)
        if (!isSaidByAdBlock) notices.show(BrowserNotice.FormNotResent)
    }

    /**
     * « Tout effacer » dans l'Historique : la page reste ouverte dessous, mais ni un titre tardif ni la fin de son
     * chargement ne la remettent dans l'historique ou la dernière page. Vaut jusqu'à la prochaine navigation.
     */
    fun forgetOpenPage() {
        isPageForgotten = true
        lastPage.forget()
    }

    /**
     * L'utilisateur agit sur la page (clic du curseur, touche du mode éléments) : il a pu focaliser un champ, l'état d'IME du
     * moteur redevient fiable ([PageTextFocus]).
     */
    fun onPageInteraction() = pageTextFocus.onPageInteraction()

    /**
     * Seule lecture du « champ de saisie de la page focalisé » : la réponse du moteur ([isEditorFocusedInEngine]) n'est crue que
     * si une page est affichée et que son état d'IME n'est pas périmé.
     */
    fun isAwaitingText(isEditorFocusedInEngine: Boolean): Boolean =
        pageTextFocus.isTextFieldFocused(isEditorFocusedInEngine, isPageDisplayed)

    /** L'écran est quitté : l'adresse d'un site monopage encore en attente est la dernière page. */
    fun onScreenClosed() {
        pageQuestions.closeAll()
        lastPage.flush()
    }

    companion object {
        val OFF_SCREEN_LOSS_GRACE = 3.seconds
        val ANNOUNCE_DELAY = 300.milliseconds

        /** Le reste du clic suit le pop-up de près ; un formulaire ne se voit qu'à sa requête, quelques dizaines de ms plus tard. */
        val RELAUNCH_DELAY = 150.milliseconds
    }
}
