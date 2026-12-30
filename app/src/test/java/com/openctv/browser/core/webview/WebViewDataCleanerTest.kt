package com.openctv.browser.core.webview

import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewDatabase
import androidx.webkit.WebStorageCompat
import androidx.webkit.WebViewFeature
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.common.TestDispatcherProvider
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebViewDataCleanerTest {
    private val cookies = mockk<CookieManager>(relaxed = true)
    private val storage = mockk<WebStorage>(relaxed = true)
    private val database = mockk<WebViewDatabase>(relaxed = true)
    private val cleaner = WebViewDataCleaner(mockk(relaxed = true), TestDispatcherProvider(UnconfinedTestDispatcher()))

    @Before
    fun setUp() {
        mockkStatic(CookieManager::class, WebStorage::class, WebViewDatabase::class, WebStorageCompat::class, WebViewFeature::class)
        mockkConstructor(WebView::class)
        every { CookieManager.getInstance() } returns cookies
        every { cookies.removeAllCookies(any()) } answers { firstArg<ValueCallback<Boolean>>().onReceiveValue(true) }
        every { WebStorage.getInstance() } returns storage
        every { WebViewDatabase.getInstance(any()) } returns database
        every { WebStorageCompat.deleteBrowsingData(any(), any<Runnable>()) } answers { secondArg<Runnable>().run() }
        every { anyConstructed<WebView>().clearCache(true) } just Runs
        every { anyConstructed<WebView>().destroy() } just Runs
    }

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `Given a recent engine When site data is cleared Then everything goes, service workers included`() = runTest {
        every { WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA) } returns true

        val result = cleaner.clearSiteData()

        assertThat(result).isEqualTo(Resource.Success(SiteDataErasure.Complete))
        verify(exactly = 1) { WebStorageCompat.deleteBrowsingData(storage, any<Runnable>()) }
        verify(exactly = 1) { database.clearHttpAuthUsernamePassword() }
    }

    @Test
    fun `Given an old engine When site data is cleared Then cookies, storage and cache go and the result says what is left`() = runTest {
        every { WebViewFeature.isFeatureSupported(WebViewFeature.DELETE_BROWSING_DATA) } returns false

        val result = cleaner.clearSiteData()

        assertThat(result).isEqualTo(Resource.Success(SiteDataErasure.ServiceWorkersKept))
        verify(exactly = 1) { cookies.removeAllCookies(any()) }
        verify(exactly = 1) { storage.deleteAllData() }
        verify(exactly = 1) { anyConstructed<WebView>().clearCache(true) }
        verify(exactly = 1) { database.clearHttpAuthUsernamePassword() }
    }
}
