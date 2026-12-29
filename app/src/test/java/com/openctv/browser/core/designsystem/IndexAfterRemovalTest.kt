package com.openctv.browser.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class IndexAfterRemovalTest {
    @Test
    fun `Given three sites When the user removes the first or the middle one Then focus goes to the site that takes its place`() {
        assertThat(focusedAfterRemoving("arte.tv")).isEqualTo("nas.maison")
        assertThat(focusedAfterRemoving("nas.maison")).isEqualTo("wikipedia.org")
    }

    @Test
    fun `Given three sites When the user removes the last one Then focus goes to the previous site`() {
        assertThat(focusedAfterRemoving("wikipedia.org")).isEqualTo("nas.maison")
    }

    @Test
    fun `Given a single site When the user removes it Then no row is left to focus`() {
        assertThat(focusedAfterRemoving("arte.tv", sites = listOf("arte.tv"))).isNull()
    }

    @Test
    fun `Given the list shrank by more than the removed site When the focus is chosen Then it stays on the last site shown`() {
        assertThat(indexAfterRemoval(removed = 4, newSize = 2)).isEqualTo(1)
    }

    private fun focusedAfterRemoving(
        removed: String,
        sites: List<String> = listOf("arte.tv", "nas.maison", "wikipedia.org"),
    ): String? {
        val remaining = sites - removed
        return indexAfterRemoval(removed = sites.indexOf(removed), newSize = remaining.size)?.let(remaining::get)
    }
}
