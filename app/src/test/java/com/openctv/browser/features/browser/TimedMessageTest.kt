package com.openctv.browser.features.browser

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.features.browser.domain.TimedMessage
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TimedMessageTest {

    @Test
    fun `Given a message about to fade When another one replaces it Then the user can read the new one for its whole duration`() =
        runTest {
            // Given
            val message = TimedMessage<String>(backgroundScope, 4.seconds)
            message.show("zoom saved")
            advanceTimeBy(3_999)

            // When
            message.show("favorite failed")

            // Then
            advanceTimeBy(3_999)
            runCurrent()
            assertThat(message.current.value).isEqualTo("favorite failed")
            advanceTimeBy(1)
            runCurrent()
            assertThat(message.current.value).isNull()
        }
}
