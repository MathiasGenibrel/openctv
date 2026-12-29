package com.openctv.browser.core.webview

import android.net.Uri
import android.webkit.WebResourceRequest
import io.mockk.every
import io.mockk.mockk

/** Requête telle que le moteur la présente. */
fun webRequest(
    url: String,
    isMainFrame: Boolean = false,
    referer: String? = null,
    hasGesture: Boolean = false,
    isRedirect: Boolean = false,
    method: String = "GET",
): WebResourceRequest {
    val uri = mockk<Uri>()
    every { uri.toString() } returns url
    return mockk {
        every { this@mockk.url } returns uri
        every { isForMainFrame } returns isMainFrame
        every { hasGesture() } returns hasGesture
        every { this@mockk.isRedirect } returns isRedirect
        every { this@mockk.method } returns method
        every { requestHeaders } returns listOfNotNull(referer?.let { "Referer" to it }).toMap()
    }
}
