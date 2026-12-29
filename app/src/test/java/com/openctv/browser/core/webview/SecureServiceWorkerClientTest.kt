package com.openctv.browser.core.webview

import android.webkit.WebResourceResponse
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import com.openctv.browser.features.adblock.data.AdBlockInterceptor
import com.openctv.browser.features.adblock.data.FilterListParser
import com.openctv.browser.features.adblock.domain.BlockedRequestCounter
import com.openctv.browser.features.adblock.domain.DefaultAdBlockEngine
import com.openctv.browser.features.settings.domain.Settings
import com.openctv.browser.features.settings.domain.SettingsContract
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Requêtes relayées par le service worker d'un site : mêmes règles que celles de ses pages. */
class SecureServiceWorkerClientTest {
    private val ad = "https://ads.example.com/banner.js"
    private val news = "https://news.example.org/article"
    private val engine = DefaultAdBlockEngine().apply { updateFilters(FilterListParser.parse("||ads.example.com^\n")) }
    private val counter = BlockedRequestCounter()
    private val blocked = mockk<WebResourceResponse>()
    private val settings = mockk<SettingsContract> {
        every { current } returns Settings(isAdBlockEnabled = true)
        every { settings } returns MutableStateFlow(Resource.Success(Settings(isAdBlockEnabled = true)))
    }
    private var shownPage: String? = news
    private val client = SecureServiceWorkerClient(AdBlockInterceptor(engine, settings, counter) { blocked }) { shownPage }

    @Test
    fun `Given a site with a service worker When it relays an ad Then the ad is blocked and counted for the site`() {
        val response = client.shouldInterceptRequest(webRequest(ad, referer = "https://news.example.org/sw.js"))

        assertThat(response).isSameInstanceAs(blocked)
        assertThat(blockedOn(news)).isEqualTo(1)
    }

    @Test
    fun `Given the blocker is off for the site on screen When any service worker relays a listed request Then nothing is blocked`() {
        engine.updateDisabledSites(listOf("news.example.org"))

        assertThat(client.shouldInterceptRequest(webRequest(ad, referer = "https://news.example.org/sw.js"))).isNull()
        assertThat(client.shouldInterceptRequest(webRequest(ad, referer = "https://player.example.net/sw.js"))).isNull()
        assertThat(client.shouldInterceptRequest(webRequest(ad))).isNull()
        assertThat(blockedOn(news)).isEqualTo(0)
    }

    @Test
    fun `Given a site with the blocker off is opening When its worker answers before the page starts Then nothing is blocked`() {
        engine.updateDisabledSites(listOf("video.example.tv"))

        val response = client.shouldInterceptRequest(webRequest(ad, referer = "https://video.example.tv/"))

        assertThat(response).isNull()
    }

    @Test
    fun `Given no page is known at all When a service worker sends a request Then it passes`() {
        shownPage = null

        assertThat(client.shouldInterceptRequest(webRequest(ad))).isNull()
    }

    @Test
    fun `Given a worker that hides its address When it relays an ad Then the page on screen decides`() {
        assertThat(client.shouldInterceptRequest(webRequest(ad))).isSameInstanceAs(blocked)
        assertThat(blockedOn(news)).isEqualTo(1)
    }

    @Test
    fun `Given a listed site the user opens When its service worker fetches the page itself Then the page is never blocked`() {
        val response = client.shouldInterceptRequest(webRequest("https://ads.example.com/", isMainFrame = true))

        assertThat(response).isNull()
    }

    /** Nombre lu par le menu de la page. */
    private fun blockedOn(site: String): Int = runBlocking { counter.observe(site).first() }
}
