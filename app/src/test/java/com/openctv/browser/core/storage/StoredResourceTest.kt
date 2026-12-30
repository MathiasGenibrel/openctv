package com.openctv.browser.core.storage

import app.cash.turbine.test
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StoredResourceTest {

    @Test
    fun `Given storage that fails on the first read When it becomes readable again Then the value arrives without restarting the app`() = runTest {
        val store = FakeStringSetStore(setOf("arte.tv")).apply { readFailure = IOException("disque occupé") }
        val state = store.entries.asResourceState(backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()
        assertThat(state.value).isEqualTo(Resource.Error("disque occupé"))

        store.readFailure = null
        advanceTimeBy(1_001)

        assertThat(state.value).isEqualTo(Resource.Success(setOf("arte.tv")))
    }

    @Test
    fun `Given storage that cannot be read When the app starts Then the error is known at once and nobody waits for the retries`() = runTest {
        val store = FakeStringSetStore().apply { readFailure = IOException("illisible") }

        store.entries.asResource().test {
            assertThat(awaitItem()).isEqualTo(Resource.Error("illisible"))
            assertThat(currentTime).isEqualTo(0)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `Given storage unreadable for hours When it comes back Then it is read within ten seconds`() = runTest {
        val store = FakeStringSetStore(setOf("arte.tv")).apply { readFailure = IOException("illisible") }
        val state = store.entries.asResourceState(backgroundScope, StandardTestDispatcher(testScheduler))
        advanceTimeBy(3 * 3_600_000L)

        store.readFailure = null
        advanceTimeBy(10_001)

        assertThat(state.value).isEqualTo(Resource.Success(setOf("arte.tv")))
    }

    @Test
    fun `Given a read that recovered When the user saves a change Then the new value is shown`() = runTest {
        val store = FakeStringSetStore().apply { readFailure = IOException("illisible") }
        val state = store.entries.asResourceState(backgroundScope, StandardTestDispatcher(testScheduler))
        runCurrent()
        store.readFailure = null
        advanceTimeBy(1_001)

        store.update { it + "arte.tv" }
        runCurrent()

        assertThat(state.value).isEqualTo(Resource.Success(setOf("arte.tv")))
    }

    @Test
    fun `Given a write that fails When it is reported Then the message is kept and a cancellation is never swallowed`() = runTest {
        assertThat(resourceOf { }).isEqualTo(Resource.Success(Unit))
        assertThat(resourceOf { throw IOException("disque plein") }).isEqualTo(Resource.Error("disque plein"))
        assertThrows(CancellationException::class.java) {
            runBlocking { resourceOf { throw CancellationException("écran quitté") } }
        }
    }
}
