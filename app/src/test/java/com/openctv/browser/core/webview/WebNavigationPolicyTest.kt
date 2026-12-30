package com.openctv.browser.core.webview

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.security.SiteHost
import java.time.Instant
import org.junit.Test

class WebNavigationPolicyTest {

    @Test
    fun `Given a regular web link When the page navigates Then http and https are allowed`() {
        assertThat(WebNavigationPolicy.isUrlAllowed("https://www.arte.tv/fr/")).isTrue()
        assertThat(WebNavigationPolicy.isUrlAllowed("http://example.org")).isTrue()
        assertThat(WebNavigationPolicy.isUrlAllowed("  HTTPS://Example.org ")).isTrue()
    }

    @Test
    fun `Given a link to an external app or local resource When the user clicks it Then it is refused`() {
        val refused = listOf(
            "intent://scan/#Intent;scheme=zxing;end",
            "market://details?id=com.example",
            "file:///sdcard/secret.html",
            "javascript:alert(1)",
            "content://com.example/data",
            "data:text/html,<h1>x</h1>",
            "about:blank",
            "",
        )
        refused.forEach { url ->
            assertThat(WebNavigationPolicy.isUrlAllowed(url)).isFalse()
        }
        assertThat(WebNavigationPolicy.isUrlAllowed(null)).isFalse()
    }

    @Test
    fun `Given an invalid HTTPS certificate and no exception When WebView asks what to do Then the load never proceeds`() {
        val noException: (SiteException) -> Boolean = { false }

        assertThat(SslErrorPolicy.shouldProceed(true, "https://nas.maison/", "ab12", noException)).isFalse()
    }

    @Test
    fun `Given the user trusted this exact certificate for the host When the main page fails its check Then the load proceeds`() {
        val trusted = setOf(SiteException.Certificate("nas.maison", "ab12"))

        assertThat(SslErrorPolicy.shouldProceed(true, "https://NAS.maison:8443/x", "ab12", trusted::contains)).isTrue()
    }

    @Test
    fun `Given a trusted certificate When the host presents another certificate Then the load does not proceed`() {
        val trusted = setOf(SiteException.Certificate("nas.maison", "ab12"))

        assertThat(SslErrorPolicy.shouldProceed(true, "https://nas.maison/", "ff99", trusted::contains)).isFalse()
    }

    @Test
    fun `Given a trusted certificate for a host When another host or www of it fails Then the load does not proceed`() {
        val trusted = setOf(SiteException.Certificate("nas.maison", "ab12"))

        assertThat(SslErrorPolicy.shouldProceed(true, "https://www.nas.maison/", "ab12", trusted::contains)).isFalse()
        assertThat(SslErrorPolicy.shouldProceed(true, "https://evil.example/", "ab12", trusted::contains)).isFalse()
    }

    @Test
    fun `Given a trusted certificate When a subresource of the page fails Then it is never allowed to proceed`() {
        val trusted = setOf(SiteException.Certificate("nas.maison", "ab12"))

        assertThat(SslErrorPolicy.shouldProceed(false, "https://nas.maison/app.js", "ab12", trusted::contains)).isFalse()
    }

    @Test
    fun `Given a certificate that could not be read When an exception exists for the host Then the load does not proceed`() {
        val trusted = setOf(SiteException.Certificate("nas.maison", "ab12"))

        assertThat(SslErrorPolicy.shouldProceed(true, "https://nas.maison/", null, trusted::contains)).isFalse()
        assertThat(SslErrorPolicy.shouldProceed(true, null, "ab12", trusted::contains)).isFalse()
    }

    @Test
    fun `Given the SSL error codes of Android When the cause is shown Then each maps to a distinct reason`() {
        assertThat(certificateProblemOf(0)).isEqualTo(CertificateProblem.NotYetValid)
        assertThat(certificateProblemOf(1)).isEqualTo(CertificateProblem.Expired)
        assertThat(certificateProblemOf(2)).isEqualTo(CertificateProblem.NameMismatch)
        assertThat(certificateProblemOf(3)).isEqualTo(CertificateProblem.Untrusted)
        assertThat(certificateProblemOf(4)).isEqualTo(CertificateProblem.Invalid)
        assertThat(certificateProblemOf(5)).isEqualTo(CertificateProblem.Invalid)
    }

    @Test
    fun `Given a date error When the certificate validity ended before now Then the cause is expired`() {
        val now = Instant.parse("2026-10-21T10:00:00Z")
        val problem = certificateProblemOf(4, Instant.parse("2014-01-01T00:00:00Z"), Instant.parse("2015-04-12T23:59:59Z"), now)

        assertThat(problem).isEqualTo(CertificateProblem.Expired)
    }

    @Test
    fun `Given a date error When the certificate validity starts after now Then the cause is not yet valid`() {
        val now = Instant.parse("2026-10-21T10:00:00Z")
        val problem = certificateProblemOf(4, Instant.parse("2030-01-01T00:00:00Z"), Instant.parse("2031-01-01T00:00:00Z"), now)

        assertThat(problem).isEqualTo(CertificateProblem.NotYetValid)
    }

    @Test
    fun `Given a date error When the certificate dates are unreadable or consistent Then the cause stays invalid`() {
        val now = Instant.parse("2026-10-21T10:00:00Z")

        assertThat(certificateProblemOf(4, null, null, now)).isEqualTo(CertificateProblem.Invalid)
        assertThat(certificateProblemOf(4, Instant.parse("2025-01-01T00:00:00Z"), Instant.parse("2027-01-01T00:00:00Z"), now))
            .isEqualTo(CertificateProblem.Invalid)
    }

    @Test
    fun `Given a main page over http without exception When the page navigates Then a warning replaces it`() {
        val decision = WebNavigationPolicy.navigationOf("http://192.168.1.10/", isMainFrame = true) { false }

        assertThat(decision).isEqualTo(NavigationDecision.WarnHttp("192.168.1.10"))
    }

    @Test
    fun `Given an http host allowed by the user When the main page navigates Then it is allowed`() {
        val decision = WebNavigationPolicy.navigationOf("http://192.168.1.10:8080/a", isMainFrame = true) { it == "192.168.1.10" }

        assertThat(decision).isEqualTo(NavigationDecision.Allow)
    }

    @Test
    fun `Given an http host allowed by the user When a redirect leads to another http host Then the warning comes back`() {
        val decision = WebNavigationPolicy.navigationOf("http://other.example/", isMainFrame = true) { it == "192.168.1.10" }

        assertThat(decision).isEqualTo(NavigationDecision.WarnHttp("other.example"))
    }

    @Test
    fun `Given an https page or a subframe When it navigates Then no http warning applies`() {
        assertThat(WebNavigationPolicy.navigationOf("https://arte.tv/", isMainFrame = true) { false })
            .isEqualTo(NavigationDecision.Allow)
        assertThat(WebNavigationPolicy.navigationOf("http://ads.example/frame", isMainFrame = false) { false })
            .isEqualTo(NavigationDecision.Allow)
    }

    @Test
    fun `Given a non web address When it navigates Then it is refused even with exceptions`() {
        assertThat(WebNavigationPolicy.navigationOf("intent://x", isMainFrame = true) { true })
            .isEqualTo(NavigationDecision.Refuse)
    }

    @Test
    fun `Given a player embedded as blob or data When its frame opens Then it is shown, but never as the page itself`() {
        val embedded = listOf("blob:https://arte.tv/1b2c", "data:text/html,<video></video>", "BLOB:https://arte.tv/1b2c")

        embedded.forEach { url ->
            assertThat(WebNavigationPolicy.navigationOf(url, isMainFrame = false) { false }).isEqualTo(NavigationDecision.Allow)
            assertThat(WebNavigationPolicy.navigationOf(url, isMainFrame = true) { true }).isEqualTo(NavigationDecision.Refuse)
        }
    }

    @Test
    fun `Given a frame of the page When it opens another app or a local file Then it is refused`() {
        listOf("intent://x", "market://details?id=com.example", "file:///sdcard/x.html", "content://x/y").forEach { url ->
            assertThat(WebNavigationPolicy.navigationOf(url, isMainFrame = false) { true }).isEqualTo(NavigationDecision.Refuse)
        }
    }

    @Test
    fun `Given an http address whose host cannot be read When it navigates Then it warns and nothing can allow it`() {
        val decision = WebNavigationPolicy.navigationOf("http://exa%6Dple.com/", isMainFrame = true) { true }

        assertThat(decision).isEqualTo(NavigationDecision.WarnHttp(null))
    }

    @Test
    fun `Given an SSL error on the page itself When it is reported Then it breaks the page but a subresource error does not`() {
        assertThat(SslErrorPolicy.isMainFrameError("https://bad.example/", "https://bad.example/")).isTrue()
        assertThat(SslErrorPolicy.isMainFrameError("https://cdn.bad/x.js", "https://good.example/")).isFalse()
    }

    @Test
    fun `Given a page requested without trailing slash When the SSL error reports it with one Then it still breaks the page`() {
        assertThat(SslErrorPolicy.isMainFrameError("https://expired.badssl.com/", "https://expired.badssl.com")).isTrue()
        assertThat(SslErrorPolicy.isMainFrameError("https://Expired.BadSSL.com/a/", "https://expired.badssl.com/a#x")).isTrue()
        assertThat(SslErrorPolicy.isMainFrameError("https://expired.badssl.com/", "https://other.org/")).isFalse()
        assertThat(SslErrorPolicy.isMainFrameError("https://expired.badssl.com/", null)).isFalse()
    }

    @Test
    fun `Given a main frame request before any page started When its certificate fails Then the error is for the page, not a subresource`() {
        val tracker = MainFrameTracker()

        tracker.onRequest("https://expired.badssl.com/", isMainFrame = true)
        tracker.onRequest("https://cdn.example/app.js", isMainFrame = false)

        assertThat(tracker.isMainFrameError("https://expired.badssl.com/")).isTrue()
        assertThat(tracker.isMainFrameError("https://cdn.example/app.js")).isFalse()
    }

    @Test
    fun `Given a redirect of the main frame When the redirect target has a bad certificate Then the error is for the page`() {
        val tracker = MainFrameTracker()

        tracker.onRequest("http://bad.example/", isMainFrame = true)
        tracker.onRequest("https://bad.example/login", isMainFrame = true)

        assertThat(tracker.isMainFrameError("https://bad.example/login")).isTrue()
    }

    @Test
    fun `Given a page asking for permissions When they are requested Then only a protected video alone can be put to the user`() {
        val protectedMedia = "android.webkit.resource.PROTECTED_MEDIA_ID"
        val refused = listOf(
            "android.webkit.resource.VIDEO_CAPTURE",
            "android.webkit.resource.AUDIO_CAPTURE",
            "android.webkit.resource.MIDI_SYSEX",
            "android.webkit.resource.UNKNOWN",
        )

        assertThat(PagePermissionPolicy.canAskUser(listOf(protectedMedia))).isTrue()
        assertThat(PagePermissionPolicy.canAskUser(emptyList())).isFalse()
        refused.forEach { resource ->
            assertThat(PagePermissionPolicy.canAskUser(listOf(resource))).isFalse()
            assertThat(PagePermissionPolicy.canAskUser(listOf(protectedMedia, resource))).isFalse()
        }
    }

    @Test
    fun `Given WebView error codes When the main page fails Then the cause tells offline from certificate problems`() {
        assertThat(loadErrorCauseOf(-2)).isEqualTo(LoadErrorCause.Unreachable)
        assertThat(loadErrorCauseOf(-6)).isEqualTo(LoadErrorCause.Unreachable)
        assertThat(loadErrorCauseOf(-8)).isEqualTo(LoadErrorCause.Unreachable)
        assertThat(loadErrorCauseOf(-11)).isEqualTo(LoadErrorCause.InvalidCertificate)
        assertThat(loadErrorCauseOf(-1)).isEqualTo(LoadErrorCause.Unknown)
    }

    @Test
    fun `Given an internal site over http When it is visited then allowed once Then the warning comes first and the next visit is direct`() {
        val url = "http://gitlab-dashboard.tools.internal/projects"
        val host = SiteHost.of(url)
        val allowed = mutableSetOf<String>()

        val first = WebNavigationPolicy.navigationOf(url, isMainFrame = true) { it in allowed }
        host?.let(allowed::add)
        val second = WebNavigationPolicy.navigationOf(url, isMainFrame = true) { it in allowed }

        assertThat(host).isEqualTo("gitlab-dashboard.tools.internal")
        assertThat(first).isEqualTo(NavigationDecision.WarnHttp(host))
        assertThat(second).isEqualTo(NavigationDecision.Allow)
    }
}
