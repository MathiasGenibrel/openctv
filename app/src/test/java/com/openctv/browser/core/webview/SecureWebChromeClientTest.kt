package com.openctv.browser.core.webview

import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class SecureWebChromeClientTest {
    private val listener = mockk<WebPageListener>(relaxed = true)
    private val webView = mockk<PointerAwareWebView>(relaxed = true)
    private val client = SecureWebChromeClient(listener, mockk(relaxed = true))

    @Test
    fun `Given a page asking for the camera and the microphone When the request arrives Then it is denied and nothing is granted`() {
        val request = mockk<PermissionRequest>(relaxed = true) {
            every { resources } returns arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE, PermissionRequest.RESOURCE_AUDIO_CAPTURE)
        }

        client.onPermissionRequest(request)

        verify(exactly = 1) { request.deny() }
        verify(exactly = 0) { request.grant(any()) }
    }

    @Test
    fun `Given a page asking for the location When the prompt arrives Then it is refused without being remembered`() {
        val callback = mockk<GeolocationPermissions.Callback>(relaxed = true)

        client.onGeolocationPermissionsShowPrompt("https://meteo.example/", callback)

        verify(exactly = 1) { callback.invoke("https://meteo.example/", false, false) }
    }

    @Test
    fun `Given a page loading When it advances Then the screen gets that progress`() {
        every { webView.progress } returns 40

        client.onProgressChanged(webView, 40)

        verify(exactly = 1) { listener.onProgressChanged(40) }
    }

    @Test
    fun `Given a load stopped without any page When the engine ends on a last 10 percent Then the screen is told that nothing loads any more`() {
        every { webView.progress } returns 100

        client.onProgressChanged(webView, 10)

        verify(exactly = 1) { listener.onProgressChanged(100) }
        verify(exactly = 0) { listener.onProgressChanged(10) }
    }

    @Test
    fun `Given a new link followed just after a load stopped without any page When the late 100 percent arrives Then the new link is still awaited`() {
        every { webView.progress } returns 10

        client.onProgressChanged(webView, 100)

        verify(exactly = 1) { listener.onProgressChanged(10) }
        verify(exactly = 0) { listener.onProgressChanged(100) }
    }

    @Test
    fun `Given a link stopped without any page over a page still loading When the engine says 100 percent Then the screen hears it`() {
        // L'arrêt remet à zéro la progression de la page affichée, qui continue de charger.
        every { webView.progress } returns 0

        client.onProgressChanged(webView, 100)

        verify(exactly = 1) { listener.onProgressChanged(100) }
    }

    @Test
    fun `Given a dead renderer When its last progress arrives Then the screen does not hear it`() {
        every { webView.isRendererGone } returns true

        client.onProgressChanged(webView, 100)

        verify(exactly = 0) { listener.onProgressChanged(any()) }
    }
}
