package com.openctv.browser.features.browser.ui

import androidx.lifecycle.Lifecycle.Event
import com.openctv.browser.core.webview.PointerAwareWebView
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.verifyOrder
import org.junit.Test

class WebViewLifecycleTest {
    private val webView = mockk<PointerAwareWebView>(relaxed = true)

    private fun app(vararg events: Event) = events.forEach(webView::follow)

    @Test
    fun `Given a page playing When the user leaves the app and comes back Then it stops until the app is shown again`() {
        app(Event.ON_PAUSE, Event.ON_STOP, Event.ON_START, Event.ON_RESUME)

        verifyOrder {
            webView.onPause()
            webView.onAppHidden()
            webView.onAppShown()
            webView.onResume()
        }
    }

    @Test
    fun `Given a system panel over the app When it opens and closes Then the page is not stopped`() {
        app(Event.ON_PAUSE, Event.ON_RESUME)

        verify(exactly = 0) { webView.onAppHidden() }
    }

    @Test
    fun `Given a page whose renderer died in the background When the app comes back Then the dead page stays asleep but the next one can run`() {
        every { webView.isRendererGone } returns true

        app(Event.ON_START, Event.ON_RESUME)

        verify(exactly = 1) { webView.onAppShown() }
        verify(exactly = 0) { webView.onResume() }
    }
}
