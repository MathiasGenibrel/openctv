package com.openctv.browser.core.webview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** À quelle page appartient une requête : le bloqueur coupé sur un site doit l'être dès sa première ressource. */
class RequestPageTest {
    private val siteA = "https://site-a.fr/article"
    private val siteB = "https://www.site-b.fr/video"
    private val page = RequestPage()

    @Test
    fun `Given a page on screen When the next site already loads its first scripts Then they belong to the next site`() {
        page.onPageStarted(siteA)

        page.onMainFrameRequest(siteB)

        assertThat(page.pageOf(siteB)).isEqualTo(siteB)
        assertThat(page.pageOf("https://www.site-b.fr/")).isEqualTo(siteB)
        assertThat(page.pageOf("https://www.site-b.fr:443/app.css")).isEqualTo(siteB)
        assertThat(page.pageOf("https://WWW.SITE-B.FR")).isEqualTo(siteB)
    }

    @Test
    fun `Given the next site is requested When the page on screen still loads images Then they belong to the page on screen`() {
        page.onPageStarted(siteA)

        page.onMainFrameRequest(siteB)

        assertThat(page.pageOf(siteA)).isEqualTo(siteA)
        assertThat(page.pageOf(null)).isEqualTo(siteA)
        assertThat(page.pageOf("https://www.site-b.fr.evil.example/")).isEqualTo(siteA)
        assertThat(page.pageOf("https://evil.example/?u=https://www.site-b.fr/")).isEqualTo(siteA)
    }

    @Test
    fun `Given a page on screen When a third party frame or stylesheet asks for a resource Then it still belongs to the page`() {
        page.onMainFrameRequest(siteA)
        page.onPageStarted(siteA)

        assertThat(page.pageOf("https://cdn.example.net/style.css")).isEqualTo(siteA)
        assertThat(page.pageOf("https://player.example.org/")).isEqualTo(siteA)
    }

    @Test
    fun `Given the very first page When its resources arrive before it starts Then they already belong to it`() {
        assertThat(page.pageOf(null)).isNull()

        page.onMainFrameRequest(siteB)

        assertThat(page.pageOf(null)).isEqualTo(siteB)
        assertThat(page.pageOf("https://cdn.example.net/")).isEqualTo(siteB)
    }

    @Test
    fun `Given the address redirects to https or to another site When the first resources arrive Then they belong to the final site`() {
        page.onPageStarted(siteA)

        page.onMainFrameRequest("http://site-b.fr/")
        assertThat(page.pageOf("https://site-b.fr/")).isEqualTo("http://site-b.fr/")

        page.onMainFrameRequest("https://m.site-b.fr/")
        assertThat(page.pageOf("https://m.site-b.fr/")).isEqualTo("https://m.site-b.fr/")
    }

    @Test
    fun `Given a link to a file on another site When nothing opens Then a frame of that site still belongs to the page on screen`() {
        page.onPageStarted(siteA)
        page.onMainFrameRequest("https://player.example.org/menu.pdf")

        page.onNavigationAbandoned()

        assertThat(page.pageOf("https://player.example.org/embed")).isEqualTo(siteA)
    }
}
