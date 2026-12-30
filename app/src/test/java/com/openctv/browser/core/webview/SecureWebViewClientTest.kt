package com.openctv.browser.core.webview

import android.net.http.SslError
import android.os.Message
import android.webkit.HttpAuthHandler
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.features.browser.FakeSecurityExceptions
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.After
import org.junit.Before
import org.junit.Test

class SecureWebViewClientTest {
    private val url = "https://www.arte.tv/fr/"
    private val listener = mockk<WebPageListener>(relaxed = true)
    private val webView = mockk<PointerAwareWebView>(relaxed = true)
    private val exceptions = FakeSecurityExceptions()
    private val interceptor = mockk<RequestInterceptor>(relaxed = true)
    private var isProcessEnded = false
    private val httpAuthMemory = HttpAuthMemory { isProcessEnded = true }
    private val client =
        SecureWebViewClient(listener, interceptor, exceptions, cosmetics = { CosmeticSelection.EMPTY }, httpAuthMemory)

    private val httpUrl = "http://192.168.1.10/"
    private val nasUrl = "https://nas.maison/"
    private val shortLink = "https://go.example/app"
    private val appLink = "intent://maps.example#Intent;end"
    private val adUrl = "https://popads.example/land"
    private val sslHandler = mockk<SslErrorHandler>(relaxed = true)

    /** Certificat lisible d'empreinte `ab12` : la lecture d'un vrai certificat dépend d'Android. */
    @Before
    fun setUp() {
        mockkObject(CertificateDetails.Companion)
        every { CertificateDetails.of(any()) } returns
            CertificateDetails(issuedTo = "nas.maison", validUntil = null, validFrom = null, fingerprint = "ab12")
    }

    @After
    fun tearDown() = unmockkObject(CertificateDetails.Companion)

    private fun sslErrorOn(errorUrl: String) = mockk<SslError>(relaxed = true) { every { url } returns errorUrl }

    @Test
    fun `Given a page on screen When its renderer dies Then the app stays open and the screen is told`() {
        val isHandled = client.onRenderProcessGone(webView, mockk())

        assertThat(isHandled).isTrue()
        verify(exactly = 1) { webView.onRendererGone() }
        verify(exactly = 1) { listener.onRendererGone() }
    }

    @Test
    fun `Given a page on screen When the user follows a link or the page leaves by itself Then the screen is told which before the server answers`() {
        val isIntercepted = client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true, hasGesture = true))
        client.shouldOverrideUrlLoading(webView, webRequest(nasUrl, isMainFrame = true, hasGesture = false))

        assertThat(isIntercepted).isFalse()
        verify(exactly = 1) { listener.onNavigationRequested(url, isRedirect = false, hasGesture = true) }
        verify(exactly = 1) { listener.onNavigationRequested(nasUrl, isRedirect = false, hasGesture = false) }
    }

    @Test
    fun `Given a link followed When the server redirects it Then the screen knows it is the same navigation`() {
        client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true, isRedirect = true))

        verify(exactly = 1) { listener.onNavigationRequested(url, isRedirect = true, hasGesture = any()) }
    }

    @Test
    fun `Given a refused link, an http link or a frame of the page When it is followed Then no page is announced as loading`() {
        client.shouldOverrideUrlLoading(webView, webRequest("intent://scan/", isMainFrame = true))
        client.shouldOverrideUrlLoading(webView, webRequest("http://neverssl.com/", isMainFrame = true))
        client.shouldOverrideUrlLoading(webView, webRequest("https://ads.example/"))

        verify(exactly = 0) { listener.onNavigationRequested(any(), any(), any()) }
    }

    @Test
    fun `Given a dead renderer When late events of its page arrive Then neither the screen nor the dead view hears them`() {
        client.onRenderProcessGone(webView, mockk())

        client.onPageStarted(webView, url, null)
        client.doUpdateVisitedHistory(webView, url, false)
        client.onPageCommitVisible(webView, url)
        client.onPageFinished(webView, url)
        client.onReceivedError(webView, mockk(), mockk())

        verify(exactly = 1) { webView.onRendererGone() }
        verify(exactly = 1) { listener.onRendererGone() }
        confirmVerified(webView, listener)
    }

    @Test
    fun `Given a page with a script on a host with a bad certificate When the script loads Then it is cancelled and the page stays`() {
        client.shouldInterceptRequest(webView, webRequest(url, isMainFrame = true))
        exceptions.allowed += SiteException.Certificate("cdn.example", "ab12")

        client.onReceivedSslError(webView, sslHandler, sslErrorOn("https://cdn.example/app.js"))

        verify(exactly = 1) { sslHandler.cancel() }
        verify(exactly = 0) { sslHandler.proceed() }
        verify(exactly = 0) { listener.onLoadError(any()) }
    }

    @Test
    fun `Given a site with a bad certificate and no exception When its page opens Then it is cancelled once and the warning shows`() {
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))

        client.onReceivedSslError(webView, sslHandler, sslErrorOn(nasUrl))

        verify(exactly = 1) { sslHandler.cancel() }
        verify(exactly = 0) { sslHandler.proceed() }
        verify(exactly = 1) { listener.onLoadError(match { it.warning?.exception == SiteException.Certificate("nas.maison", "ab12") }) }
    }

    @Test
    fun `Given the user trusted this certificate When its page opens Then it shows and is marked as not verified`() {
        exceptions.allowed += SiteException.Certificate("nas.maison", "ab12")
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))

        client.onReceivedSslError(webView, sslHandler, sslErrorOn(nasUrl))

        verify(exactly = 1) { sslHandler.proceed() }
        verify(exactly = 0) { sslHandler.cancel() }
        verify(exactly = 1) { listener.onUnverifiedCertificateAccepted(nasUrl) }
        verify(exactly = 0) { listener.onLoadError(any()) }
    }

    @Test
    fun `Given an http page reached from history without exception When it starts Then it is stopped and the warning replaces it`() {
        client.onPageStarted(webView, httpUrl, null)

        verifyOrder {
            webView.stopLoading()
            listener.onLoadError(WebLoadError(httpUrl, LoadErrorCause.Unknown, SecurityWarning.InsecureHttp(httpUrl, "192.168.1.10")))
        }
        verify(exactly = 0) { listener.onPageStarted(any()) }
    }

    @Test
    fun `Given a form that posts to an http page When it is sent Then nothing leaves the TV in clear`() {
        val response = client.shouldInterceptRequest(webView, webRequest(httpUrl, isMainFrame = true))

        assertThat(response).isNotNull()
        verify(exactly = 0) { interceptor.intercept(any(), any(), any()) }
    }

    @Test
    fun `Given a page on screen When it sends a form, opens a page or posts from a script Then the screen is told about the form only, on its own thread`() {
        val onMainThread = mutableListOf<Runnable>()
        every { webView.post(capture(onMainThread)) } returns true

        client.shouldInterceptRequest(webView, webRequest(url, isMainFrame = true))
        client.shouldInterceptRequest(webView, webRequest("https://www.arte.tv/stats", method = "POST"))
        client.shouldInterceptRequest(webView, webRequest("https://www.arte.tv/login", isMainFrame = true, method = "POST"))

        verify(exactly = 0) { listener.onFormSent() }
        onMainThread.forEach { it.run() }
        verify(exactly = 1) { listener.onFormSent() }
    }

    @Test
    fun `Given an http host the user allowed When its page is requested Then it goes through`() {
        exceptions.allowed += SiteException.Http("192.168.1.10")
        every { interceptor.intercept(any(), any(), any()) } returns null

        assertThat(client.shouldInterceptRequest(webView, webRequest(httpUrl, isMainFrame = true))).isNull()
        assertThat(client.shouldOverrideUrlLoading(webView, webRequest(httpUrl, isMainFrame = true))).isFalse()
    }

    @Test
    fun `Given a link to an http page When the user follows it Then the page is not opened and the warning shows`() {
        val isRefused = client.shouldOverrideUrlLoading(webView, webRequest(httpUrl, isMainFrame = true, hasGesture = true))

        assertThat(isRefused).isTrue()
        verify(exactly = 1) { listener.onLoadError(match { it.warning is SecurityWarning.InsecureHttp }) }
    }

    @Test
    fun `Given a link to another app When the user clicks it Then it is refused, the screen is told and no page is reported`() {
        val mail = "mailto:contact@arte.tv"

        val isRefused = client.shouldOverrideUrlLoading(webView, webRequest(mail, isMainFrame = true, hasGesture = true))
        client.onPageFinished(webView, mail)

        assertThat(isRefused).isTrue()
        verify(exactly = 1) { listener.onContentRefused(RefusedContent.Link, hasGesture = true) }
        verify(exactly = 0) { listener.onPageFinished(any()) }
    }

    @Test
    fun `Given a clicked web link When it redirects to another app Then the screen is told the user clicked`() {
        client.shouldOverrideUrlLoading(webView, webRequest(shortLink, isMainFrame = true, hasGesture = true))
        client.shouldOverrideUrlLoading(webView, webRequest("https://hop.example/", isMainFrame = true, isRedirect = true))

        val isRefused = client.shouldOverrideUrlLoading(webView, webRequest(appLink, isMainFrame = true, isRedirect = true))

        assertThat(isRefused).isTrue()
        verify(exactly = 1) { listener.onContentRefused(RefusedContent.Link, hasGesture = true) }
    }

    @Test
    fun `Given a page reached by a click When it opens by itself a web link that redirects to an app Then no click is reported`() {
        client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true, hasGesture = true))
        client.onPageStarted(webView, url, null)
        client.shouldOverrideUrlLoading(webView, webRequest(shortLink, isMainFrame = true))

        client.shouldOverrideUrlLoading(webView, webRequest(appLink, isMainFrame = true, isRedirect = true))

        verify(exactly = 1) { listener.onContentRefused(RefusedContent.Link, hasGesture = false) }
    }

    @Test
    fun `Given a clicked web link on its way When the page tries to open an app by itself Then only the redirect counts as the click`() {
        client.shouldOverrideUrlLoading(webView, webRequest(shortLink, isMainFrame = true, hasGesture = true))

        client.shouldOverrideUrlLoading(webView, webRequest("intent://ad#Intent;end", isMainFrame = true))
        client.shouldOverrideUrlLoading(webView, webRequest(appLink, isMainFrame = true, isRedirect = true))

        verifyOrder {
            listener.onContentRefused(RefusedContent.Link, hasGesture = false)
            listener.onContentRefused(RefusedContent.Link, hasGesture = true)
        }
    }

    @Test
    fun `Given a frame of the page When it tries to open another app Then it is refused silently`() {
        val isRefused = client.shouldOverrideUrlLoading(webView, webRequest("intent://ad#Intent;end", isMainFrame = false))

        assertThat(isRefused).isTrue()
        verify(exactly = 0) { listener.onContentRefused(any(), any()) }
    }

    @Test
    fun `Given a link to a file When the engine offers to download it Then the screen is told`() {
        client.onDownloadOffered()

        verify(exactly = 1) { listener.onContentRefused(RefusedContent.File, hasGesture = true) }
    }

    @Test
    fun `Given a page on screen When the next site asks for its first scripts before it starts Then the blocker sees the next site`() {
        client.shouldInterceptRequest(webView, webRequest(url, isMainFrame = true))
        client.onPageStarted(webView, url, null)
        client.shouldInterceptRequest(webView, webRequest("https://site-b.fr/", isMainFrame = true))

        client.shouldInterceptRequest(webView, webRequest("https://cdn.example/app.js", referer = "https://site-b.fr/"))
        client.shouldInterceptRequest(webView, webRequest("https://cdn.example/logo.png", referer = url))

        verify(exactly = 1) { interceptor.intercept("https://cdn.example/app.js", "https://site-b.fr/", false) }
        verify(exactly = 1) { interceptor.intercept("https://cdn.example/logo.png", url, false) }
    }

    // --- Mot de passe HTTP

    /** Demande remontée à l'écran pour [host] ; [isFirstTry] faux : le serveur vient de refuser un mot de passe. */
    private fun askPassword(handler: HttpAuthHandler, host: String, isFirstTry: Boolean = true): HttpAuthRequest? {
        val asked = mutableListOf<HttpAuthRequest>()
        every { handler.useHttpAuthUsernamePassword() } returns isFirstTry
        every { listener.onHttpAuthRequested(capture(asked)) } answers { }
        client.onReceivedHttpAuthRequest(webView, handler, host, "zone")
        return asked.singleOrNull()
    }

    private val authHandler = mockk<HttpAuthHandler>(relaxed = true)

    @Test
    fun `Given a NAS page protected by a password When the user signs in Then the server gets it once and the app must forget it when closed`() {
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))
        httpAuthMemory.forgetOnExit()
        assertThat(isProcessEnded).isFalse()

        val request = askPassword(authHandler, "nas.maison")!!
        request.proceed("admin", "secret")
        request.dismiss()

        assertThat(request.isForPage).isTrue()
        assertThat(request.isInClear).isFalse()
        assertThat(request.isRetry).isFalse()
        verify(exactly = 1) { authHandler.proceed("admin", "secret") }
        verify(exactly = 0) { authHandler.cancel() }
        httpAuthMemory.forgetOnExit()
        assertThat(isProcessEnded).isTrue()
    }

    @Test
    fun `Given a protected page over http with a refused password When it asks again Then the screen knows both`() {
        exceptions.allowed += SiteException.Http("192.168.1.10")
        client.shouldInterceptRequest(webView, webRequest(httpUrl, isMainFrame = true))

        val request = askPassword(authHandler, "192.168.1.10", isFirstTry = false)!!

        assertThat(request.isInClear).isTrue()
        assertThat(request.isRetry).isTrue()
    }

    @Test
    fun `Given a protected page the user gives up on When it is cancelled Then its load stops before the engine shows an empty page`() {
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))

        askPassword(authHandler, "nas.maison")!!.cancel()

        verifyOrder {
            webView.stopLoading()
            authHandler.cancel()
        }
    }

    @Test
    fun `Given a page on screen When one of its own images asks for a password and the user gives up Then the page is not stopped`() {
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))
        client.onPageStarted(webView, nasUrl, null)

        val request = askPassword(authHandler, "nas.maison")!!
        request.cancel()

        assertThat(request.isForPage).isFalse()
        verify(exactly = 1) { authHandler.cancel() }
        verify(exactly = 0) { webView.stopLoading() }
    }

    @Test
    fun `Given a page on screen When a resource of another host asks for a password Then it is cancelled without any question`() {
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))
        client.onPageStarted(webView, nasUrl, null)

        assertThat(askPassword(authHandler, "tracker.example")).isNull()

        verify(exactly = 1) { authHandler.cancel() }
    }

    /** [shown] à l'écran, puis un lien vers la page du NAS, protégée. */
    private fun givenLinkToNasFollowedFrom(shown: String) {
        // Câblage de la fabrique : tout arrêt de la vue est annoncé au client.
        every { webView.stopLoading() } answers { client.onLoadingStopped() }
        client.shouldInterceptRequest(webView, webRequest(shown, isMainFrame = true))
        client.onPageStarted(webView, shown, null)
        client.shouldOverrideUrlLoading(webView, webRequest(nasUrl, isMainFrame = true, hasGesture = true))
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))
    }

    @Test
    fun `Given a protected page given up on, stopped, refused, sent to http or lost to an ad popup When the page still on screen loads an image of its host Then no question comes back`() {
        val endings = listOf<() -> Unit>(
            { askPassword(mockk(relaxed = true), "nas.maison")!!.cancel() },
            { webView.stopLoading() },
            { client.onReceivedSslError(webView, sslHandler, sslErrorOn(nasUrl)) },
            { client.shouldOverrideUrlLoading(webView, webRequest("http://nas.maison/", isMainFrame = true, isRedirect = true)) },
            { client.shouldOverrideUrlLoading(webView, webRequest(adUrl, isMainFrame = true, hasGesture = true)) },
        )
        every { interceptor.refusesPopup(adUrl, url) } returns true

        endings.forEach { giveUp ->
            givenLinkToNasFollowedFrom(url)
            giveUp()
            val imageHandler = mockk<HttpAuthHandler>(relaxed = true)

            assertThat(askPassword(imageHandler, "nas.maison")).isNull()
            verify(exactly = 1) { imageHandler.cancel() }
        }
    }

    @Test
    fun `Given a protected page given up on When the page on screen, of the same host, loads a protected image Then the question is about the image only`() {
        val shown = "https://nas.maison/accueil"
        givenLinkToNasFollowedFrom(shown)
        askPassword(mockk(relaxed = true), "nas.maison")!!.cancel()

        val request = askPassword(authHandler, "nas.maison")!!
        request.cancel()

        assertThat(request.isForPage).isFalse()
        verify(exactly = 1) { webView.stopLoading() }
    }

    @Test
    fun `Given a protected page given up on When the user opens it again Then it asks for its password again`() {
        givenLinkToNasFollowedFrom(url)
        askPassword(mockk(relaxed = true), "nas.maison")!!.cancel()

        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))

        assertThat(askPassword(authHandler, "nas.maison")!!.isForPage).isTrue()
    }

    @Test
    fun `Given a dead renderer When its page still asks for a password Then it is cancelled and the dead view is left alone`() {
        client.shouldInterceptRequest(webView, webRequest(nasUrl, isMainFrame = true))
        val before = askPassword(authHandler, "nas.maison")!!
        client.onRenderProcessGone(webView, mockk())
        val lateHandler = mockk<HttpAuthHandler>(relaxed = true)

        client.onReceivedHttpAuthRequest(webView, lateHandler, "nas.maison", "zone")
        before.cancel()

        verify(exactly = 1) { lateHandler.cancel() }
        verify(exactly = 1) { authHandler.cancel() }
        verify(exactly = 0) { webView.stopLoading() }
    }

    @Test
    fun `Given a page whose title the engine does not announce again When it finishes Then the screen is told its title first`() {
        every { webView.url } returns url
        every { webView.title } returns "ARTE"

        client.onPageStarted(webView, url, null)
        client.onPageFinished(webView, url)

        verifyOrder {
            listener.onPageStarted(url)
            listener.onTitleChanged("ARTE")
            listener.onPageFinished(url)
        }
    }

    @Test
    fun `Given a page already replaced by the next one When its end is announced late Then it never takes the title of the next page`() {
        client.onPageStarted(webView, url, null)
        every { webView.url } returns "https://site-b.fr/"
        every { webView.title } returns "Site B"

        client.onPageCommitVisible(webView, url)
        client.onPageFinished(webView, url)

        verify(exactly = 0) { listener.onTitleChanged(any()) }
    }

    @Test
    fun `Given a page that comes from a form When it is reloaded Then the form is never sent again and the screen is told unless the page is dead`() {
        val dontResend = mockk<Message>(relaxed = true)
        val resend = mockk<Message>(relaxed = true)

        client.onFormResubmission(webView, dontResend, resend)
        client.onRenderProcessGone(webView, mockk())
        client.onFormResubmission(webView, dontResend, resend)

        verify(exactly = 2) { dontResend.sendToTarget() }
        verify(exactly = 0) { resend.sendToTarget() }
        verify(exactly = 1) { listener.onFormResubmissionRefused() }
    }

    @Test
    fun `Given a page flagged by Safe Browsing When it is blocked Then the alert shows without offering a report to Google`() {
        val callback = mockk<SafeBrowsingResponse>(relaxed = true)

        client.onSafeBrowsingHit(webView, webRequest(url, isMainFrame = true), 1, callback)

        verify(exactly = 1) { callback.showInterstitial(false) }
        confirmVerified(callback)
    }

    private fun showPageWithAds() {
        client.onPageStarted(webView, url, null)
        every { interceptor.refusesPopup(adUrl, url) } returns true
    }

    @Test
    fun `Given a page on screen When a click opens an ad popup Then the page stays, the screen is told and no page is reported`() {
        showPageWithAds()

        val isRefused = client.shouldOverrideUrlLoading(webView, webRequest(adUrl, isMainFrame = true, hasGesture = true))
        client.onPageFinished(webView, adUrl)

        assertThat(isRefused).isTrue()
        verify(exactly = 1) { listener.onAdPopupRefused(adUrl) }
        verify(exactly = 0) { listener.onNavigationRequested(any(), any(), any()) }
        verify(exactly = 0) { listener.onPageFinished(any()) }
    }

    @Test
    fun `Given an ad popup in http When a click opens it Then it is refused instead of showing the http warning`() {
        val httpAd = "http://popads.example/land"
        client.onPageStarted(webView, url, null)
        every { interceptor.refusesPopup(httpAd, url) } returns true

        assertThat(client.shouldOverrideUrlLoading(webView, webRequest(httpAd, isMainFrame = true, hasGesture = true))).isTrue()

        verify(exactly = 0) { listener.onLoadError(any()) }
    }

    @Test
    fun `Given a typed address or a favorite When it redirects to a listed site Then the page opens`() {
        showPageWithAds()

        val isRefused = client.shouldOverrideUrlLoading(webView, webRequest(adUrl, isMainFrame = true, isRedirect = true))

        assertThat(isRefused).isFalse()
        verify(exactly = 0) { listener.onAdPopupRefused(any()) }
    }

    @Test
    fun `Given no page yet or a frame of the page When a listed site is requested Then the popup rules are not asked`() {
        client.shouldOverrideUrlLoading(webView, webRequest(adUrl, isMainFrame = true))
        showPageWithAds()
        client.shouldOverrideUrlLoading(webView, webRequest(adUrl, isMainFrame = false))

        verify(exactly = 0) { interceptor.refusesPopup(any(), any()) }
        verify(exactly = 0) { listener.onAdPopupRefused(any()) }
    }

    @Test
    fun `Given a link that holds a password When it is followed and loads Then the screen never receives the password`() {
        val link = "https://admin:secret@nas.maison/"

        client.shouldOverrideUrlLoading(webView, webRequest(link, isMainFrame = true, hasGesture = true))
        client.onPageStarted(webView, link, null)
        client.doUpdateVisitedHistory(webView, link, false)
        client.onPageCommitVisible(webView, link)
        client.onPageFinished(webView, link)

        verifyOrder {
            listener.onNavigationRequested(nasUrl, isRedirect = false, hasGesture = true)
            listener.onPageStarted(nasUrl)
            listener.onUrlChanged(nasUrl, any(), any())
            listener.onPageCommitVisible(nasUrl)
            listener.onPageFinished(nasUrl)
        }
    }

    @Test
    fun `Given a link that holds a password When its page is refused or fails Then the warning and the error never show the password`() {
        val request = webRequest("https://admin:secret@nas.maison/", isMainFrame = true)
        client.shouldOverrideUrlLoading(webView, webRequest("http://admin:secret@192.168.1.10/", isMainFrame = true, hasGesture = true))
        client.shouldInterceptRequest(webView, request)
        client.onReceivedSslError(webView, sslHandler, sslErrorOn("https://admin:secret@nas.maison/"))
        client.onReceivedError(webView, request, mockk(relaxed = true))

        val errors = mutableListOf<WebLoadError>()
        verify(exactly = 3) { listener.onLoadError(capture(errors)) }
        assertThat(errors.map { it.url }).containsExactly(httpUrl, nasUrl, nasUrl).inOrder()
        assertThat(errors.mapNotNull { it.warning?.url }).containsExactly(httpUrl, nasUrl).inOrder()
    }

    @Test
    fun `Given a link that holds a password When the user leaves the app Then the engine forgets it`() {
        client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true, hasGesture = true))
        httpAuthMemory.forgetOnExit()
        assertThat(isProcessEnded).isFalse()

        client.shouldOverrideUrlLoading(webView, webRequest("https://admin:secret@nas.maison/", isMainFrame = true, hasGesture = true))
        httpAuthMemory.forgetOnExit()

        assertThat(isProcessEnded).isTrue()
    }
}
