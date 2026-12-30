package com.openctv.browser.core.designsystem

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.text.TextRange
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import org.junit.Test

class FieldExitTest {
    private val left = AndroidKeyEvent.KEYCODE_DPAD_LEFT
    private val right = AndroidKeyEvent.KEYCODE_DPAD_RIGHT
    private val up = AndroidKeyEvent.KEYCODE_DPAD_UP
    private val down = AndroidKeyEvent.KEYCODE_DPAD_DOWN

    private fun press(code: Int, repeat: Int = 0) = KeyEvent(
        mockk<AndroidKeyEvent> {
            every { keyCode } returns code
            every { action } returns AndroidKeyEvent.ACTION_DOWN
            every { repeatCount } returns repeat
        },
    )

    @Test
    fun `Given the text cursor at the end When the user presses Right Then the focus reaches the clear button`() {
        assertThat(fieldExitOf(press(right), TextRange(3), textLength = 3)).isEqualTo(FocusDirection.Right)
    }

    @Test
    fun `Given the text cursor at the start When the user presses Left Then the focus reaches the back button`() {
        assertThat(fieldExitOf(press(left), TextRange(0), textLength = 3)).isEqualTo(FocusDirection.Left)
    }

    @Test
    fun `Given the text cursor inside the text When the user presses Left or Right Then it moves in the text`() {
        assertThat(fieldExitOf(press(left), TextRange(1), textLength = 3)).isNull()
        assertThat(fieldExitOf(press(right), TextRange(1), textLength = 3)).isNull()
    }

    @Test
    fun `Given Right held through the text When its end is reached Then the focus stays in the field`() {
        assertThat(fieldExitOf(press(right, repeat = 4), TextRange(3), textLength = 3)).isNull()
    }

    @Test
    fun `Given a field prefilled and selected or being edited When the user presses Up or Down Then the focus always leaves it`() {
        listOf(TextRange(0, 3), TextRange(1), TextRange(3)).forEach { selection ->
            assertThat(fieldExitOf(press(up), selection, textLength = 3)).isEqualTo(FocusDirection.Up)
            assertThat(fieldExitOf(press(down), selection, textLength = 3)).isEqualTo(FocusDirection.Down)
        }
    }
}
