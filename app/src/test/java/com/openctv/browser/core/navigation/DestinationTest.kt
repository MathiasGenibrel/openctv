package com.openctv.browser.core.navigation

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DestinationTest {

    private fun roundTrip(destination: Destination) = Destination.decode(Destination.encode(destination))

    @Test
    fun `Given a page whose url contains colons When the activity is recreated Then the same page is restored`() {
        val browser = Destination.Browser("https://example.org:8080/a?b=c:d")

        assertThat(roundTrip(browser)).isEqualTo(browser)
        assertThat(roundTrip(Destination.Settings)).isEqualTo(Destination.Settings)
        assertThat(roundTrip(Destination.History())).isEqualTo(Destination.History())
    }

    @Test
    fun `Given a page reopened from the history When the activity is recreated Then it still returns to that entry`() {
        val browser = Destination.Browser("https://example.org:8080/a?b=c:d", openedFromHistoryEntry = 42)
        val history = Destination.History(focusedEntryId = 42)

        assertThat(roundTrip(browser)).isEqualTo(browser)
        assertThat(roundTrip(history)).isEqualTo(history)
    }

    @Test
    fun `Given a page opened from the history When Back leaves the browser Then it returns to the history on that entry`() {
        val fromHistory = Destination.Browser("https://www.arte.tv/", openedFromHistoryEntry = 7)
        val fromHome = Destination.Browser("https://www.arte.tv/")

        assertThat(fromHistory.returnTo).isEqualTo(Destination.History(focusedEntryId = 7))
        assertThat(fromHome.returnTo).isEqualTo(Destination.Home)
    }

    @Test
    fun `Given the user followed links When Android kills the app Then the page on screen is reopened, not the first one`() {
        val opened = "https://www.arte.tv/"
        val visited = listOf("https://www.arte.tv/fr/", "https://www.arte.tv/fr/videos/1/", "http://192.168.1.10/")

        val reopened = visited.fold(opened) { saved, shown -> Destination.urlToReopen(savedUrl = saved, shownUrl = shown) }

        assertThat(reopened).isEqualTo("http://192.168.1.10/")
    }

    @Test
    fun `Given a page that could not be reopened When Android kills the app Then the previous one is`() {
        val saved = "https://www.arte.tv/fr/"
        val endlessUrl = "https://www.arte.tv/#" + "a".repeat(Destination.MaxSavedUrlLength)

        listOf("about:blank", "blob:https://www.arte.tv/1", "", endlessUrl).forEach { shown ->
            assertThat(Destination.urlToReopen(savedUrl = saved, shownUrl = shown)).isEqualTo(saved)
        }
    }

    @Test
    fun `Given the page stores are still being read When the app starts Then only a page waits for them`() {
        val page = Destination.Browser("http://192.168.1.10/")
        val screens = listOf(Destination.Home, Destination.Settings, Destination.History())

        assertThat(page.isReady(isPageReady = false)).isFalse()
        assertThat(page.isReady(isPageReady = true)).isTrue()
        screens.forEach { assertThat(it.isReady(isPageReady = false)).isTrue() }
    }

    @Test
    fun `Given a token saved while the search was a destination When restored Then the user lands on the home`() {
        assertThat(Destination.decode("search:Browse:Browser:https://arte.tv")).isEqualTo(Destination.Home)
        assertThat(Destination.decode("unknown")).isEqualTo(Destination.Home)
    }

    @Test
    fun `Given an old history entry that holds a password When the activity is saved Then the password is left out`() {
        val url = "http://admin:secret@192.168.1.10/"

        assertThat(roundTrip(Destination.Browser(url))).isEqualTo(Destination.Browser("http://192.168.1.10/"))
        assertThat(roundTrip(Destination.Browser(url, openedFromHistoryEntry = 7)))
            .isEqualTo(Destination.Browser("http://192.168.1.10/", openedFromHistoryEntry = 7))
    }
}
