package com.openctv.browser.core.webview

import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test

class SecureWebChromeClientTest {
    private val client = SecureWebChromeClient(mockk(relaxed = true), mockk(relaxed = true))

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
}
