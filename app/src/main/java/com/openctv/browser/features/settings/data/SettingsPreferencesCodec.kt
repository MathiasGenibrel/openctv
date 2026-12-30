package com.openctv.browser.features.settings.data

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.openctv.browser.core.security.WebAddress.withoutCredentials
import com.openctv.browser.core.webview.WebNavigationPolicy
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.features.settings.domain.CursorSpeed
import com.openctv.browser.features.settings.domain.HudHideDelay
import com.openctv.browser.features.settings.domain.SearchEngine
import com.openctv.browser.features.settings.domain.Settings
import com.openctv.browser.features.settings.domain.StartPage

/** Conversion [Settings] <-> préférences DataStore. Toute valeur absente ou inconnue retombe sur le défaut. */
internal object SettingsPreferencesCodec {
    private val SearchEngineKey = stringPreferencesKey("search_engine")
    private val StartPageKey = stringPreferencesKey("start_page")
    private val HudHideDelayKey = stringPreferencesKey("hud_hide_delay")
    private val CursorSpeedKey = stringPreferencesKey("cursor_speed")
    private val PageZoomKey = stringPreferencesKey("page_zoom")
    private val AdBlockKey = booleanPreferencesKey("ad_block_enabled")
    private val CookieBannerKey = booleanPreferencesKey("cookie_banner_block_enabled")
    private val LastPageKey = stringPreferencesKey("last_page")

    private const val HomeToken = "home"
    private const val LastPageToken = "last"
    private const val SitePrefix = "site:"

    fun decode(preferences: Preferences): Settings {
        val defaults = Settings()
        return Settings(
            searchEngine = SearchEngine.fromId(preferences[SearchEngineKey]),
            startPage = decodeStartPage(preferences[StartPageKey]),
            hudHideDelay = HudHideDelay.fromId(preferences[HudHideDelayKey]),
            cursorSpeed = CursorSpeed.fromId(preferences[CursorSpeedKey]),
            pageZoom = PageZoom.fromId(preferences[PageZoomKey]) ?: defaults.pageZoom,
            isAdBlockEnabled = preferences[AdBlockKey] ?: defaults.isAdBlockEnabled,
            isCookieBannerBlockEnabled = preferences[CookieBannerKey] ?: defaults.isCookieBannerBlockEnabled,
            lastPage = preferences[LastPageKey]?.let(::withoutCredentials),
        )
    }

    /**
     * N'écrit que ce qui change entre [from] (la valeur stockée, décodée) et [to] : visiter une page n'enregistre pas les
     * défauts du moment comme des choix de l'utilisateur, un défaut modifié dans une version future s'appliquera donc. Seule
     * exception : un mot de passe stocké par une version précédente dans la page de démarrage, retiré du fichier.
     */
    fun encodeChanges(from: Settings, to: Settings, into: MutablePreferences) {
        if (to.searchEngine != from.searchEngine) into[SearchEngineKey] = to.searchEngine.id
        val holdsCredentials = into[StartPageKey]?.let { withoutCredentials(it) != it } ?: false
        if (to.startPage != from.startPage || holdsCredentials) into[StartPageKey] = encodeStartPage(to.startPage)
        if (to.hudHideDelay != from.hudHideDelay) into[HudHideDelayKey] = to.hudHideDelay.id
        if (to.cursorSpeed != from.cursorSpeed) into[CursorSpeedKey] = to.cursorSpeed.id
        if (to.pageZoom != from.pageZoom) into[PageZoomKey] = to.pageZoom.id
        if (to.isAdBlockEnabled != from.isAdBlockEnabled) into[AdBlockKey] = to.isAdBlockEnabled
        if (to.isCookieBannerBlockEnabled != from.isCookieBannerBlockEnabled) {
            into[CookieBannerKey] = to.isCookieBannerBlockEnabled
        }
        val lastPage = to.lastPage
        if (lastPage == null) into.remove(LastPageKey) else into[LastPageKey] = lastPage
    }

    private fun encodeStartPage(page: StartPage): String = when (page) {
        StartPage.Home -> HomeToken
        StartPage.LastPage -> LastPageToken
        is StartPage.Site -> SitePrefix + page.url
    }

    /**
     * Un site déjà choisi est relu sans repasser par les règles de saisie : elles peuvent changer, pas son choix. Seuls ses
     * identifiants, que les premières versions gardaient, sont retirés : le panneau de connexion les demandera.
     */
    private fun decodeStartPage(raw: String?): StartPage {
        if (raw == LastPageToken) return StartPage.LastPage
        val hasSite = raw != null && raw.startsWith(SitePrefix)
        val url = if (hasSite) raw.removePrefix(SitePrefix) else null
        val isWebPage = WebNavigationPolicy.isUrlAllowed(url)
        return if (url != null && isWebPage) StartPage.Site(withoutCredentials(url)) else StartPage.Default
    }
}
