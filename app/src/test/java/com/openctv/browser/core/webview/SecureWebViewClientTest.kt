package com.openctv.browser.core.webview

import android.net.http.SslError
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
    private val client = SecureWebViewClient(listener, interceptor, exceptions, cosmetics = { CosmeticSelection.EMPTY })

    private val httpUrl = "http://192.168.1.10/"
    private val nasUrl = "https://nas.maison/"
    private val shortLink = "https://go.example/app"
    private val appLink = "intent://maps.example#Intent;end"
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
    fun `Given a page on screen When the user follows a link Then the screen is told before the server answers`() {
        val isIntercepted = client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true))

        assertThat(isIntercepted).isFalse()
        verify(exactly = 1) { listener.onNavigationRequested(url, isRedirect = false) }
    }

    @Test
    fun `Given a link followed When the server redirects it Then the screen knows it is the same navigation`() {
        client.shouldOverrideUrlLoading(webView, webRequest(url, isMainFrame = true, isRedirect = true))

        verify(exactly = 1) { listener.onNavigationRequested(url, isRedirect = true) }
    }

    @Test
    fun `Given a refused link, an http link or a frame of the page When it is followed Then no page is announced as loading`() {
        client.shouldOverrideUrlLoading(webView, webRequest("intent://scan/", isMainFrame = true))
        client.shouldOverrideUrlLoading(webView, webRequest("http://neverssl.com/", isMainFrame = true))
        client.shouldOverrideUrlLoading(webView, webRequest("https://ads.example/"))

        verify(exactly = 0) { listener.onNavigationRequested(any(), any()) }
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
    fun `Given a page flagged by Safe Browsing When it is blocked Then the alert shows without offering a report to Google`() {
        val callback = mockk<SafeBrowsingResponse>(relaxed = true)

        client.onSafeBrowsingHit(webView, webRequest(url, isMainFrame = true), 1, callback)

        verify(exactly = 1) { callback.showInterstitial(false) }
        confirmVerified(callback)
    }

    private val adUrl = "https://popads.example/land"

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
        verify(exactly = 0) { listener.onNavigationRequested(any(), any()) }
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
}
