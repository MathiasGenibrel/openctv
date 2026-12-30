package com.openctv.browser.features.search.di

import android.content.Context
import com.openctv.browser.core.storage.localPreferences
import com.openctv.browser.features.search.data.RecentSearchesImpl
import com.openctv.browser.features.search.domain.RecentSearchesContract
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.module

private val Context.recentSearchesDataStore by localPreferences("recent_searches")

val searchModule = module {
    single<RecentSearchesContract> { RecentSearchesImpl(androidContext().recentSearchesDataStore) }
}
