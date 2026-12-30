package com.openctv.browser.features.search

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.features.search.domain.InputResolver
import com.openctv.browser.features.search.domain.ResolvedInput
import com.openctv.browser.features.settings.domain.SearchEngine
import org.junit.Test

class InputResolverTest {

    private fun resolve(input: String, engine: SearchEngine = SearchEngine.DuckDuckGo) =
        InputResolver.resolve(input, engine)

    @Test
    fun `Given DuckDuckGo When the user validates a bare domain Then the browser opens it in https`() {
        assertThat(resolve("arte.tv")).isEqualTo(ResolvedInput.Url("https://arte.tv"))
    }

    @Test
    fun `Given a domain with a path and query When validated Then the path and query are kept`() {
        assertThat(resolve("www.arte.tv/fr/videos?q=1")).isEqualTo(ResolvedInput.Url("https://www.arte.tv/fr/videos?q=1"))
    }

    @Test
    fun `Given a full web address When validated Then it is opened as typed`() {
        assertThat(resolve("https://example.org/a b".replace(" ", "%20")))
            .isEqualTo(ResolvedInput.Url("https://example.org/a%20b"))
        assertThat(resolve("HTTP://example.org")).isEqualTo(ResolvedInput.Url("HTTP://example.org"))
    }

    @Test
    fun `Given a local address When validated Then it is opened in http`() {
        assertThat(resolve("localhost:8080")).isEqualTo(ResolvedInput.Url("http://localhost:8080"))
        assertThat(resolve("localhost")).isEqualTo(ResolvedInput.Url("http://localhost"))
        assertThat(resolve("192.168.1.10:3000/admin")).isEqualTo(ResolvedInput.Url("http://192.168.1.10:3000/admin"))
        assertThat(resolve("http://intranet/")).isEqualTo(ResolvedInput.Url("http://intranet/"))
    }

    @Test
    fun `Given a private network host When validated Then it is opened in http`() {
        listOf(
            "gitlab-dashboard.tools.internal", "nas.local", "box.lan", "tv.home", "router.home.arpa",
            "srv.localdomain", "gitlab-dashboard.tools.internal:8080/a?b=1",
        ).forEach { assertThat(resolve(it)).isEqualTo(ResolvedInput.Url("http://$it")) }
    }

    @Test
    fun `Given a private network host typed in capitals When validated Then it is still opened in http`() {
        assertThat(resolve("GitLab-Dashboard.Tools.Internal")).isEqualTo(ResolvedInput.Url("http://GitLab-Dashboard.Tools.Internal"))
    }

    @Test
    fun `Given a public domain that merely contains a private word When validated Then it stays https`() {
        listOf("internal.com", "internal.evil.com", "local.example.org", "home.arpa.example.com").forEach {
            assertThat(resolve(it)).isEqualTo(ResolvedInput.Url("https://$it"))
        }
    }

    @Test
    fun `Given Google When the user validates words Then the browser opens the Google search`() {
        val result = resolve("arte documentaire", SearchEngine.Google)

        assertThat(result).isEqualTo(
            ResolvedInput.Search("arte documentaire", "https://www.google.com/search?q=arte+documentaire"),
        )
    }

    @Test
    fun `Given a single word without extension When validated Then it is a search`() {
        assertThat(resolve("arte")).isInstanceOf(ResolvedInput.Search::class.java)
    }

    @Test
    fun `Given text that only looks like an address When validated Then it is a search`() {
        listOf("3.14", "999.1.1.1", "arte.tv rocks", "foo.123", "localhost:99999", "-a.com", "a..com").forEach {
            assertThat(resolve(it)).isInstanceOf(ResolvedInput.Search::class.java)
        }
    }

    @Test
    fun `Given a dangerous scheme When validated Then it is never opened and becomes a search`() {
        listOf(
            "javascript:alert(1)", "file:///etc/passwd", "intent://scan#Intent;end", "market://details?id=x",
            "data:text/html,hi", "ftp://example.org", "mailto:me@example.org",
        ).forEach {
            val result = resolve(it)
            assertThat(result).isInstanceOf(ResolvedInput.Search::class.java)
            assertThat((result as ResolvedInput.Search).url).startsWith("https://duckduckgo.com/?q=")
        }
    }

    @Test
    fun `Given an address with credentials When validated Then it opens without them and is never a search`() {
        mapOf(
            "http://admin:motdepasse@192.168.1.1/" to "http://192.168.1.1/",
            "https://admin:motdepasse@example.org:8443/a?b=1#c" to "https://example.org:8443/a?b=1#c",
            "https://admin@example.org" to "https://example.org",
            "http://admin:p@ss@nas/" to "http://nas/",
            "http://admin:secret@[fd00::1]:8080/" to "http://[fd00::1]:8080/",
        ).forEach { (typed, opened) -> assertThat(resolve(typed)).isEqualTo(ResolvedInput.Url(opened)) }
    }

    @Test
    fun `Given credentials typed without a scheme When validated Then the site opens without them`() {
        mapOf(
            "admin:motdepasse@192.168.1.1" to "http://192.168.1.1",
            "admin:motdepasse@nas.local:8080/a" to "http://nas.local:8080/a",
            "admin:motdepasse@example.org/a?b=1" to "https://example.org/a?b=1",
            "admin:secret@[fd00::1]:8080" to "http://[fd00::1]:8080",
        ).forEach { (typed, opened) -> assertThat(resolve(typed)).isEqualTo(ResolvedInput.Url(opened)) }
    }

    @Test
    fun `Given a site name placed before an at sign When validated Then the real host is the one opened and shown`() {
        assertThat(resolve("https://arte.tv@evil.example")).isEqualTo(ResolvedInput.Url("https://evil.example"))
    }

    @Test
    fun `Given an unreadable address that may hold a password When validated Then it is neither opened nor searched`() {
        listOf(
            "http://admin:motdepasse@", "http://admin:mot de passe@192.168.1.1/", "http://admin:a/b@192.168.1.1/",
            "https://admin:secret@exemple.com:99999/", "http://admin:secret@[fd00::zz]/", "ftp://admin:secret@nas.local/",
            "admin:secret@nas", "admin:secret@192.168.1.999",
            "admin:pa#ss@192.168.1.1", "admin:a/b@nas.local", "admin:a?b@nas.local", "admin:12/3@nas.local",
        ).forEach { assertThat(resolve(it)).isEqualTo(ResolvedInput.Invalid) }
    }

    @Test
    fun `Given an email or a sentence with an at sign When validated Then it stays a search`() {
        listOf(
            "nom@exemple.com", "contact nom@exemple.com", "rendez-vous : nom@exemple.com", "@arte", "from:@arte", "qui est @arte ?",
            "https://youtube.com/@arte en direct", "mailto:nom@exemple.com", "and/or@arte",
            "site:youtube.com/@arte", "Site:tiktok.com/@arte",
        ).forEach { assertThat(resolve(it)).isInstanceOf(ResolvedInput.Search::class.java) }
    }

    @Test
    fun `Given a page address that contains an at sign When validated Then it is opened as typed`() {
        assertThat(resolve("https://youtube.com/@arte")).isEqualTo(ResolvedInput.Url("https://youtube.com/@arte"))
        assertThat(resolve("youtube.com/@arte")).isEqualTo(ResolvedInput.Url("https://youtube.com/@arte"))
    }

    @Test
    fun `Given an IPv6 address When validated Then it is opened, in http when no scheme is typed`() {
        listOf("http://[fd00::1]:8080/", "https://[2001:db8::1]/a?b=1", "http://[::ffff:192.168.1.1]", "http://[FD00::1]")
            .forEach { assertThat(resolve(it)).isEqualTo(ResolvedInput.Url(it)) }
        listOf("[fd00::1]", "[fd00::1]:8080", "[::1]:3000/admin")
            .forEach { assertThat(resolve(it)).isEqualTo(ResolvedInput.Url("http://$it")) }
    }

    @Test
    fun `Given brackets that are not an IPv6 address When validated Then it is a search`() {
        listOf("[arte]", "[1:2:3]", "[fd00::1", "[fd00::1]x", "[fd00::1]:99999", "[fe80::1%eth0]", "fd00::1", "[1::2::3]").forEach {
            assertThat(resolve(it)).isInstanceOf(ResolvedInput.Search::class.java)
        }
    }

    @Test
    fun `Given blank input When validated Then nothing is resolved`() {
        assertThat(resolve("   ")).isNull()
    }

    @Test
    fun `Given a query with special characters When validated Then the search url is encoded`() {
        val result = resolve("café & thé", SearchEngine.Qwant)

        assertThat((result as ResolvedInput.Search).url).isEqualTo("https://www.qwant.com/?q=caf%C3%A9+%26+th%C3%A9")
    }

    @Test
    fun `Given a full host name with its trailing dot When validated Then it is opened, never sent to the search engine`() {
        assertThat(resolve("gitlab.tools.internal.")).isEqualTo(ResolvedInput.Url("http://gitlab.tools.internal."))
        assertThat(resolve("http://gitlab.tools.internal./a")).isEqualTo(ResolvedInput.Url("http://gitlab.tools.internal./a"))
        listOf("arte.", "a.com..", ".").forEach { assertThat(resolve(it)).isInstanceOf(ResolvedInput.Search::class.java) }
    }
}
