package com.openctv.browser.core.webview

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.features.browser.FakeSecurityExceptions
import io.mockk.confirmVerified
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class SecureWebViewClientTest {
    private val url = "https://www.arte.tv/fr/"
    private val listener = mockk<WebPageListener>(relaxed = true)
    private val webView = mockk<PointerAwareWebView>(relaxed = true)
    private val client = SecureWebViewClient(
        listener,
        requestInterceptor = { _, _, _ -> null },
        securityExceptions = FakeSecurityExceptions(),
        cosmetics = { CosmeticSelection.EMPTY },
    )

    @Test
    fun `Given a page on screen When its renderer dies Then the app stays open and the screen is told`() {
        val isHandled = client.onRenderProcessGone(webView, mockk())

        assertThat(isHandled).isTrue()
        verify(exactly = 1) { webView.onRendererGone() }
        verify(exactly = 1) { listener.onRendererGone() }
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
