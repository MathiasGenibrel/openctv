package com.openctv.browser.core.webview

import android.webkit.WebResourceRequest
import com.google.common.truth.Truth.assertThat
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class SecureWebViewClientTest {
    private val url = "https://www.arte.tv/fr/"
    private val listener = mockk<WebPageListener>(relaxed = true)
    private val webView = mockk<PointerAwareWebView>(relaxed = true)
    private val client = SecureWebViewClient(listener)

    @Test
    fun `Given a page on screen When its renderer dies Then the app stays open and the screen is told`() {
        val isHandled = client.onRenderProcessGone(webView, mockk())

        assertThat(isHandled).isTrue()
        verify(exactly = 1) { webView.onRendererGone() }
        verify(exactly = 1) { listener.onRendererGone() }
    }

    private fun request(address: String, isMainFrame: Boolean = true) = mockk<WebResourceRequest> {
        every { url } returns mockk { every { this@mockk.toString() } returns address }
        every { isForMainFrame } returns isMainFrame
    }

    @Test
    fun `Given a page on screen When the user follows a link Then the screen is told before the server answers`() {
        val isIntercepted = client.shouldOverrideUrlLoading(webView, request(url))

        assertThat(isIntercepted).isFalse()
        verify(exactly = 1) { listener.onNavigationRequested(url) }
    }

    @Test
    fun `Given a refused link, an http link or a frame of the page When it is followed Then no page is announced as loading`() {
        client.shouldOverrideUrlLoading(webView, request("intent://scan/"))
        client.shouldOverrideUrlLoading(webView, request("http://neverssl.com/"))
        client.shouldOverrideUrlLoading(webView, request("https://ads.example/", isMainFrame = false))

        verify(exactly = 0) { listener.onNavigationRequested(any()) }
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
}
