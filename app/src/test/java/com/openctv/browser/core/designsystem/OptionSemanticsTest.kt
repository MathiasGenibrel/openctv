package com.openctv.browser.core.designsystem

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class OptionSemanticsTest {

    private fun announced(role: Role, isOn: Boolean) = SemanticsConfiguration().apply { optionState(role, isOn) }

    @Test
    fun `Given a category to erase When a screen reader reads its row Then it says whether the box is ticked`() {
        val ticked = announced(Role.Checkbox, isOn = true)
        val unticked = announced(Role.Checkbox, isOn = false)

        assertThat(ticked.getOrNull(SemanticsProperties.Role)).isEqualTo(Role.Checkbox)
        assertThat(ticked.getOrNull(SemanticsProperties.ToggleableState)).isEqualTo(ToggleableState.On)
        assertThat(unticked.getOrNull(SemanticsProperties.ToggleableState)).isEqualTo(ToggleableState.Off)
    }

    @Test
    fun `Given the ad blocker switch When a screen reader reads its row Then it is a switch with its state`() {
        val on = announced(Role.Switch, isOn = true)

        assertThat(on.getOrNull(SemanticsProperties.Role)).isEqualTo(Role.Switch)
        assertThat(on.getOrNull(SemanticsProperties.ToggleableState)).isEqualTo(ToggleableState.On)
    }

    @Test
    fun `Given exclusive options When a screen reader reads them Then the chosen one is selected and none is a toggle`() {
        val chosen = announced(Role.RadioButton, isOn = true)
        val other = announced(Role.RadioButton, isOn = false)

        assertThat(chosen.getOrNull(SemanticsProperties.Selected)).isTrue()
        assertThat(other.getOrNull(SemanticsProperties.Selected)).isFalse()
        assertThat(chosen.getOrNull(SemanticsProperties.ToggleableState)).isNull()
    }
}
