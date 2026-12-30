package com.openctv.browser.features.bookmarks

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.security.WebAddress
import com.openctv.browser.features.bookmarks.domain.BookmarkUrl
import org.junit.Test

class BookmarkUrlTest {

    @Test
    fun `Given the same site written with different case, slash and fragment When normalized Then all give one key`() {
        val variants = listOf(
            "https://arte.tv",
            "https://arte.tv/",
            "  HTTPS://Arte.TV/#top ",
        )

        val keys = variants.map(BookmarkUrl::normalize).toSet()

        assertThat(keys).containsExactly("https://arte.tv")
    }

    @Test
    fun `Given two different pages of a site When normalized Then they stay distinct`() {
        val home = BookmarkUrl.normalize("https://arte.tv/fr/")
        val other = BookmarkUrl.normalize("https://arte.tv/fr/videos/?page=2")

        assertThat(home).isEqualTo("https://arte.tv/fr")
        assertThat(other).isEqualTo("https://arte.tv/fr/videos?page=2")
    }

    @Test
    fun `Given a string that is not a valid url When normalized Then it is only trimmed`() {
        assertThat(BookmarkUrl.normalize("  not a url ")).isEqualTo("not a url")
    }

    @Test
    fun `Given a site and its www or http redirect When compared Then they share one key`() {
        val keys = listOf("https://wikipedia.org", "https://www.wikipedia.org/", "http://WWW.Wikipedia.org#x")
            .map(BookmarkUrl::key).toSet()

        assertThat(keys).containsExactly("wikipedia.org")
    }

    @Test
    fun `Given two pages of one site When compared Then their keys stay distinct`() {
        assertThat(BookmarkUrl.key("https://www.arte.tv/fr")).isNotEqualTo(BookmarkUrl.key("https://arte.tv/de"))
    }

    @Test
    fun `Given a url with port and credentials When naming the site Then only the host is kept`() {
        assertThat(BookmarkUrl.siteName("https://user@www.arte.tv:8443/fr?x=1")).isEqualTo("arte.tv")
    }

    @Test
    fun `Given an IPv6 address When naming the site Then the whole address is kept without its port`() {
        assertThat(BookmarkUrl.siteName("http://[fd00::1]:8080/admin")).isEqualTo("[fd00::1]")
        assertThat(BookmarkUrl.siteName("http://[fd00::1]")).isEqualTo("[fd00::1]")
    }

    @Test
    fun `Given an internal http site When bookmarked Then the http scheme is kept`() {
        assertThat(BookmarkUrl.normalize("http://Gitlab-Dashboard.tools.internal/"))
            .isEqualTo("http://gitlab-dashboard.tools.internal")
        assertThat(BookmarkUrl.key("http://gitlab-dashboard.tools.internal/"))
            .isEqualTo("gitlab-dashboard.tools.internal")
    }

    @Test
    fun `Given two routes of one app behind a hash When compared Then they are two favorites`() {
        val films = BookmarkUrl.key("https://nas.maison:8096/web/index.html#/films")

        assertThat(films).isNotEqualTo(BookmarkUrl.key("https://nas.maison:8096/web/index.html#/series"))
        assertThat(films).isNotEqualTo(BookmarkUrl.key("https://nas.maison:8096/web/index.html"))
        assertThat(BookmarkUrl.key("https://nas.maison/#!/films")).isNotEqualTo(BookmarkUrl.key("https://nas.maison/#!/series"))
        assertThat(films).isEqualTo(BookmarkUrl.key("http://NAS.maison:8096/web/index.html#/films/"))
    }

    @Test
    fun `Given an anchor or the entry of an app When compared Then the page stays the same favorite`() {
        val keys = listOf("https://nas.maison", "https://nas.maison/#top", "https://nas.maison/#/", "https://nas.maison/#!/")
            .map(BookmarkUrl::key).toSet()

        assertThat(keys).containsExactly("nas.maison")
    }

    @Test
    fun `Given a page title When naming the favorite Then the title is used and the site only replaces a missing one`() {
        val url = "https://www.arte.tv/fr/videos/"

        assertThat(BookmarkUrl.titleOf(url, " Arte - Programmes ")).isEqualTo("Arte - Programmes")
        assertThat(BookmarkUrl.titleOf(url, "")).isEqualTo("arte.tv")
        // Page sans titre : le moteur donne son adresse.
        assertThat(BookmarkUrl.titleOf(url, "https://www.arte.tv/fr/videos/")).isEqualTo("arte.tv")
        assertThat(BookmarkUrl.titleOf(url, "arte.tv/fr/videos")).isEqualTo("arte.tv")
    }

    @Test
    fun `Given a page without a title whose address ends with a slash When naming the favorite Then the site name replaces the address`() {
        // Le moteur titre une telle page par son adresse, sans schéma ni `www.`, espaces et accents lisibles.
        val engineTitles = mapOf(
            "http://192.168.1.10:8080/ui/" to "192.168.1.10:8080/ui/",
            "http://192.168.1.10/login/?next=https://192.168.1.10/" to "192.168.1.10/login/?next=https://192.168.1.10/",
            "http://192.168.1.10/mes%20films/%C3%A9t%C3%A9/" to "192.168.1.10/mes films/été/",
            "http://192.168.1.10/web/#/films/" to "192.168.1.10/web/#/films/",
        )

        engineTitles.forEach { (url, title) -> assertThat(BookmarkUrl.titleOf(url, title)).isEqualTo("192.168.1.10") }
        assertThat(BookmarkUrl.titleOf("https://www.nas.maison/ui/", "nas.maison/ui/")).isEqualTo("nas.maison")
        // Un vrai titre est gardé, même s'il cite une adresse.
        assertThat(BookmarkUrl.titleOf("http://192.168.1.10/", "Voir http://192.168.1.10/")).isEqualTo("Voir http://192.168.1.10/")
        assertThat(BookmarkUrl.titleOf("http://192.168.1.10/", "100 % ciné")).isEqualTo("100 % ciné")
    }

    @Test
    fun `Given an address with a user and a password When compared or kept Then only the credentials are left out`() {
        val kept = mapOf(
            "https://admin:secret@nas.maison:8096/web/?a=1/#/films/" to "https://nas.maison:8096/web/?a=1/#/films/",
            "https://admin@nas.maison/" to "https://nas.maison/",
            "http://admin:p@ss@nas_salon/ui/" to "http://nas_salon/ui/",
            "https://youtube.com/@arte" to "https://youtube.com/@arte",
            "https://nas.maison?next=a@b" to "https://nas.maison?next=a@b",
            "https://nas.maison#@haut" to "https://nas.maison#@haut",
        )

        kept.forEach { (address, expected) ->
            assertThat(WebAddress.withoutCredentials(address)).isEqualTo(expected)
            assertThat(BookmarkUrl.key(address)).isEqualTo(BookmarkUrl.key(expected))
        }
    }

    @Test
    fun `Given an address typed with capitals When naming the site Then it reads like the same site typed without`() {
        assertThat(BookmarkUrl.siteName("https://WWW.Arte.tv/Fr")).isEqualTo("arte.tv")
    }
}
