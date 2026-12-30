package com.openctv.browser.core.storage

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.common.truth.Truth.assertThat
import com.openctv.browser.core.common.DispatcherProvider
import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.common.TestDispatcherProvider
import com.openctv.browser.core.navmode.NavigationModeContract
import com.openctv.browser.core.navmode.navigationModeModule
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.security.SecurityExceptionsImpl
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.security.securityModule
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.core.zoom.PageZoomContract
import com.openctv.browser.core.zoom.SiteZoom
import com.openctv.browser.core.zoom.zoomModule
import com.openctv.browser.features.adblock.data.DisabledSitesStore
import com.openctv.browser.features.adblock.di.adBlockModule
import com.openctv.browser.features.search.di.searchModule
import com.openctv.browser.features.search.domain.RecentSearchesContract
import com.openctv.browser.features.settings.di.settingsModule
import com.openctv.browser.features.settings.domain.CursorSpeed
import com.openctv.browser.features.settings.domain.HudHideDelay
import com.openctv.browser.features.settings.domain.SearchEngine
import com.openctv.browser.features.settings.domain.Settings
import com.openctv.browser.features.settings.domain.SettingsContract
import com.openctv.browser.features.settings.domain.StartPage
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module

private val Context.corruptedPreferences by localPreferences("corrupted")

/** Vrais fichiers de préférences : ceux que les TV installées ont déjà, et un fichier corrompu. */
class StoredPreferencesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Seul ce dont `preferencesDataStore` se sert : le dossier des fichiers de l'app. */
    private val context by lazy {
        mockk<Context> {
            every { applicationContext } returns this@mockk
            every { filesDir } returns folder.root
        }
    }

    /**
     * `preferencesDataStore` n'ouvre un fichier qu'une fois par processus : un autre test du graphe Koin a pu l'ouvrir sur son
     * propre dossier. Chaque module repart ici d'un processus neuf, comme l'app après une mise à jour.
     */
    @Before
    fun startAsANewProcess() {
        PreferenceFiles.forEach { moduleFile ->
            val delegate = Class.forName(moduleFile).declaredFields.single { it.name.endsWith("DataStore\$delegate") }
                .apply { isAccessible = true }.get(null)!!
            delegate.javaClass.getDeclaredField("INSTANCE").apply { isAccessible = true }.set(delegate, null)
        }
    }

    @After
    fun stopApp() = appScope.cancel()

    private fun preferencesFile(name: String) = File(folder.root, "datastore/$name.preferences_pb")

    /** Écrit le fichier [name] comme l'ont fait les versions précédentes, puis le libère. */
    private suspend fun alreadyStored(name: String, content: (MutablePreferences) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        PreferenceDataStoreFactory.create(scope = scope) { preferencesFile(name) }.edit(content)
        scope.coroutineContext.job.cancelAndJoin()
    }

    private suspend fun <T> Flow<Resource<T>>.loaded(): T =
        withTimeout(5.seconds) { (first { it is Resource.Success } as Resource.Success).data }

    @Test
    fun `Given a TV with saved settings, exceptions, zooms and modes When the app is updated Then all of them are read as they were`() = runBlocking {
        // Given : noms de fichiers, clés et valeurs écrits par les versions installées, en toutes lettres.
        alreadyStored("settings") {
            it[stringPreferencesKey("search_engine")] = "qwant"
            it[stringPreferencesKey("start_page")] = "site:https://arte.tv"
            it[stringPreferencesKey("hud_hide_delay")] = "never"
            it[stringPreferencesKey("cursor_speed")] = "fast"
            it[stringPreferencesKey("page_zoom")] = "50"
            it[booleanPreferencesKey("ad_block_enabled")] = false
            it[booleanPreferencesKey("cookie_banner_block_enabled")] = false
            it[stringPreferencesKey("last_page")] = "https://france.tv/direct"
        }
        alreadyStored("security") { it[stringSetPreferencesKey("site_exceptions")] =
            setOf("http|192.168.1.10", "cert|nas.maison|ab12", "drm|lecteur.example") }
        alreadyStored("page_zoom") { it[stringSetPreferencesKey("site_zooms")] = setOf("arte.tv|50", "wikipedia.org|67") }
        alreadyStored("navigation_mode") { it[stringSetPreferencesKey("element_hosts")] = setOf("wikipedia.org") }
        alreadyStored("adblock") { it[stringSetPreferencesKey("disabled_sites")] = setOf("france.tv") }
        alreadyStored("recent_searches") { it[stringPreferencesKey("queries")] = "meteo\narte documentaire" }

        // When : les modules de l'app, avec leurs vrais fichiers.
        val koin = koinApplication {
            androidContext(context)
            modules(
                module { single<DispatcherProvider> { TestDispatcherProvider(Dispatchers.IO) } },
                settingsModule, securityModule, zoomModule, navigationModeModule, adBlockModule, searchModule,
            )
        }.koin

        // Then
        assertThat(koin.get<SettingsContract>().settings.loaded()).isEqualTo(
            Settings(
                searchEngine = SearchEngine.Qwant,
                startPage = StartPage.Site("https://arte.tv"),
                hudHideDelay = HudHideDelay.Never,
                cursorSpeed = CursorSpeed.Fast,
                pageZoom = PageZoom.Half,
                isAdBlockEnabled = false,
                isCookieBannerBlockEnabled = false,
                lastPage = "https://france.tv/direct",
            ),
        )
        assertThat(koin.get<SecurityExceptionsContract>().persisted.loaded())
            .containsExactly(
                SiteException.Http("192.168.1.10"), SiteException.Certificate("nas.maison", "ab12"),
                SiteException.ProtectedMedia("lecteur.example"),
            )
        assertThat(koin.get<PageZoomContract>().sites.loaded())
            .containsExactly(SiteZoom("arte.tv", PageZoom.Half), SiteZoom("wikipedia.org", PageZoom.TwoThirds))
        assertThat(koin.get<NavigationModeContract>().elementHosts.loaded()).containsExactly("wikipedia.org")
        assertThat(koin.get<DisabledSitesStore>().sites.first()).containsExactly("france.tv")
        assertThat(koin.get<RecentSearchesContract>().getRecents().loaded()).containsExactly("meteo", "arte documentaire").inOrder()
        koin.close()
    }

    @Test
    fun `Given a start page saved with its password by an old version When the app is updated Then it is read without it and the file is cleaned`() = runBlocking {
        val startPage = stringPreferencesKey("start_page")
        alreadyStored("settings") {
            it[startPage] = "site:http://admin:secret@nas.local"
            it[stringPreferencesKey("last_page")] = "http://admin:secret@nas.local/films"
        }
        val koin = koinApplication {
            androidContext(context)
            modules(module { single<DispatcherProvider> { TestDispatcherProvider(Dispatchers.IO) } }, settingsModule)
        }.koin
        val settings = koin.get<SettingsContract>()

        val read = settings.settings.loaded()
        assertThat(read.startPage).isEqualTo(StartPage.Site("http://nas.local"))
        assertThat(read.lastPage).isEqualTo("http://nas.local/films")

        settings.recordLastPage("https://arte.tv/")
        withTimeout(5.seconds) { settings.settings.first { it is Resource.Success && it.data.lastPage == "https://arte.tv/" } }
        assertThat(preferencesFile("settings").readBytes().decodeToString()).doesNotContain("secret")
        assertThat(settings.settings.loaded().startPage).isEqualTo(StartPage.Site("http://nas.local"))
        koin.close()
    }

    @Test
    fun `Given a corrupted security file When it is read Then nothing is allowed and the user can save a choice again`() = runBlocking {
        preferencesFile("corrupted").apply { parentFile?.mkdirs() }.writeBytes(byteArrayOf(0x7F, 0x13, 0x37, 0x00, 0x42))
        val nas = SiteException.Http("nas.maison")
        val exceptions = SecurityExceptionsImpl(
            store = DataStoreStringSetStore(context.corruptedPreferences, key = "site_exceptions"),
            dispatchers = TestDispatcherProvider(Dispatchers.IO),
            scope = appScope,
        )

        assertThat(exceptions.persisted.loaded()).isEmpty()
        assertThat(exceptions.isAllowed(nas)).isFalse()

        assertThat(exceptions.allow(nas, isRemembered = true)).isEqualTo(Resource.Success(Unit))
        val saved = withTimeout(5.seconds) { exceptions.persisted.first { it is Resource.Success && it.data.isNotEmpty() } }
        assertThat(saved).isEqualTo(Resource.Success(listOf(nas)))
    }

    private companion object {
        /** Fichiers Kotlin des modules qui déclarent un `localPreferences`. */
        val PreferenceFiles = listOf(
            "features.settings.di.SettingsModuleKt", "core.security.SecurityModuleKt", "core.zoom.ZoomModuleKt",
            "core.navmode.NavigationModeModuleKt", "features.adblock.di.AdBlockModuleKt", "features.search.di.SearchModuleKt",
        ).map { "com.openctv.browser.$it" }
    }
}
