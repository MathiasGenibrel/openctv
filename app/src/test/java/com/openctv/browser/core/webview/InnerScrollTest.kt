package com.openctv.browser.core.webview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class InnerScrollTest {
    private val innerScroll = InnerScroll()
    private var now = 1_000L

    /** [frames] pas d'un appui maintenu ; la page, en [pageY], bouge ou non. Renvoie à qui est allé le dernier pas. */
    private fun hold(frames: Int, pageY: (Int) -> Int, canPageScroll: Boolean = true): Boolean {
        var isForPage = false
        repeat(frames) { frame ->
            now += 16
            isForPage = innerScroll.goesToPage(canPageScroll, pageY(frame), now)
        }
        return isForPage
    }

    private fun wheel(dy: Int, pageY: Int = 0) {
        now += 16
        innerScroll.onWheelSent(dy, pageY, now)
    }

    private val canScrollUp get() = innerScroll.canScrollUp(pageY = 0)

    // --- Page ou zone interne ---

    @Test
    fun `Given an ordinary page When Down is held Then the page itself scrolls`() {
        assertThat(hold(frames = 60, pageY = { it * 17 })).isTrue()
        assertThat(innerScroll.isPageLocked).isFalse()
    }

    @Test
    fun `Given a page locked behind a modal When Down is held Then the modal scrolls after a few frames`() {
        assertThat(hold(frames = 3, pageY = { 800 })).isTrue()

        assertThat(hold(frames = 1, pageY = { 800 })).isFalse()
        assertThat(hold(frames = 60, pageY = { 800 })).isFalse()
        assertThat(innerScroll.isPageLocked).isTrue()
    }

    @Test
    fun `Given the modal closed When Down is pressed again Then the page scrolls again`() {
        hold(frames = 60, pageY = { 800 })

        now += 1_000

        assertThat(hold(frames = 10, pageY = { 800 + it * 17 })).isTrue()
    }

    @Test
    fun `Given a page that cannot scroll When Down is held Then the inner zone scrolls at once`() {
        assertThat(hold(frames = 1, pageY = { 0 }, canPageScroll = false)).isFalse()
    }

    // --- Remonter la zone avant d'ouvrir la barre d'adresse ---

    @Test
    fun `Given a zone never scrolled When Up is held Then the address bar is not delayed`() {
        wheel(-300)

        assertThat(canScrollUp).isFalse()
    }

    @Test
    fun `Given a zone scrolled down When Up is held Then it goes back up by the same distance before the address bar`() {
        wheel(500)

        wheel(-400)
        assertThat(canScrollUp).isTrue()

        wheel(-100)
        assertThat(canScrollUp).isFalse()
    }

    @Test
    fun `Given a zone scrolled down When the engine reports its top early Then the address bar can open at once`() {
        wheel(5_000)
        wheel(-200)

        innerScroll.onEndReached(deltaY = -40, now)

        assertThat(canScrollUp).isFalse()
    }

    @Test
    fun `Given a zone at its bottom When Down stays held Then the extra distance is not counted`() {
        wheel(100)
        wheel(20)
        innerScroll.onEndReached(deltaY = 40, now)

        repeat(30) { wheel(17) }
        wheel(-100)

        assertThat(canScrollUp).isFalse()
    }

    @Test
    fun `Given a list that loads more at its bottom When the user goes down again later Then the new distance counts`() {
        wheel(100)
        innerScroll.onEndReached(deltaY = 40, now)
        now += 2_000

        wheel(5_000)
        wheel(-3_000)

        assertThat(canScrollUp).isTrue()
    }

    @Test
    fun `Given the page itself scrolled by the wheel When Up is held Then nothing is left for an inner zone`() {
        wheel(972, pageY = 0)

        assertThat(innerScroll.canScrollUp(pageY = 972)).isFalse()
    }

    @Test
    fun `Given a wheel shared by the page and a zone When Up is held Then only the zone part is left to go up`() {
        wheel(972, pageY = 0)

        assertThat(innerScroll.canScrollUp(pageY = 56)).isTrue()
        wheel(-(972 - 56), pageY = 56)
        assertThat(innerScroll.canScrollUp(pageY = 56)).isFalse()
    }

    @Test
    fun `Given a zone scrolled down When another page opens Then nothing is left to scroll up`() {
        wheel(800)

        innerScroll.reset()

        assertThat(canScrollUp).isFalse()
    }

    // --- Point visé ---

    @Test
    fun `Given the pointer on a fixed header or footer When scrolling Then the zone in between is aimed at`() {
        assertThat(InnerScroll.aim(pointer = 5f, size = 1000)).isEqualTo(250f)
        assertThat(InnerScroll.aim(pointer = 995f, size = 1000)).isEqualTo(750f)
        assertThat(InnerScroll.aim(pointer = 400f, size = 1000)).isEqualTo(400f)
    }

    @Test
    fun `Given a long press When the aim is shifted across Then it stays inside the page`() {
        val aims = (0L until 1_000L step 100L).map { InnerScroll.aimAcross(pointer = 995f, size = 1000, shift = 28f, now = it) }

        assertThat(aims.toSet()).containsExactly(995f, 967f)
        assertThat(InnerScroll.aimAcross(pointer = 5f, size = 1000, shift = 28f, now = 200)).isEqualTo(33f)
    }
}
