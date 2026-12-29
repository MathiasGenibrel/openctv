package com.openctv.browser.core.navigation

import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PageStoresTest {
    private val exceptions = MutableStateFlow<Resource<List<String>>>(Resource.Loading)
    private val zooms = MutableStateFlow<Resource<List<String>>>(Resource.Loading)
    private val stores = PageStores(exceptions, zooms)

    @Test
    fun `Given a page restored before its stores are read When the last one is read Then the page opens`() = runTest {
        val opening = launch { stores.awaitRead() }

        exceptions.value = Resource.Success(listOf("192.168.1.10"))
        runCurrent()
        assertThat(opening.isCompleted).isFalse()
        assertThat(stores.areRead).isFalse()

        zooms.value = Resource.Success(emptyList())
        runCurrent()
        assertThat(opening.isCompleted).isTrue()
        assertThat(stores.areRead).isTrue()
    }

    @Test
    fun `Given a store that cannot be read When a page opens Then it does not wait forever`() = runTest {
        exceptions.value = Resource.Error("disk full")
        zooms.value = Resource.Success(emptyList())

        stores.awaitRead()

        assertThat(stores.areRead).isTrue()
    }
}
