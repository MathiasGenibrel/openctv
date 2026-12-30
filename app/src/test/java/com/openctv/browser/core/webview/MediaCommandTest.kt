package com.openctv.browser.core.webview

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MediaCommandTest {

    @Test
    fun `Given a video in fullscreen When any command is sent Then it aims at the fullscreen video before any other video of the page`() {
        MediaCommand.entries.forEach { command ->
            val script = command.script

            assertThat(script.indexOf("document.fullscreenElement"))
                .isLessThan(script.indexOf("document.querySelector('video')"))
        }
    }

    @Test
    fun `Given a page without a usable video When any command is sent Then it does nothing and fails silently`() {
        MediaCommand.entries.forEach { command ->
            assertThat(command.script).contains("if(v){")
            assertThat(command.script).contains("catch(e){}")
        }
    }

    @Test
    fun `Given a player in a frame of another site When the script cannot reach its video Then only an exact yes counts as reached`() {
        MediaCommand.entries.forEach { assertThat(it.script).endsWith("return !!v;})()") }

        assertThat(MediaCommand.isVideoReached("true")).isTrue()
        listOf(null, "null", "false", "\"true\"", "1", "{}").forEach { assertThat(MediaCommand.isVideoReached(it)).isFalse() }
    }

    @Test
    fun `Given a player out of reach in fullscreen When the user presses OK, Play or Pause Then a tap replaces them but never a seek`() {
        val tapped = MediaCommand.entries.filter { it.isDoneByTap }

        assertThat(tapped).containsExactly(MediaCommand.TogglePlayback, MediaCommand.Play, MediaCommand.Pause)
    }

    @Test
    fun `Given a video in fullscreen When the user seeks Then it moves by ten seconds without going before the start`() {
        assertThat(MediaCommand.SeekBack.script).contains("v.currentTime=Math.max(0,v.currentTime+(-10));")
        assertThat(MediaCommand.SeekForward.script).contains("v.currentTime=Math.max(0,v.currentTime+(10));")
    }
}
