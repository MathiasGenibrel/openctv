package com.openctv.browser.features.browser

import com.openctv.browser.core.common.Resource
import com.openctv.browser.core.history.PageVisitsContract
import com.openctv.browser.core.navmode.NavigationModeContract
import com.openctv.browser.core.security.SecurityExceptionsContract
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.core.zoom.PageZoomContract
import com.openctv.browser.features.bookmarks.domain.BookmarksContract
import com.openctv.browser.features.browser.ui.BrowserViewModel as RealBrowserViewModel
import kotlin.time.Duration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private object NoPageVisits : PageVisitsContract {
    override suspend fun recordVisit(url: String, title: String): Resource<Unit> = Resource.Success(Unit)
}

/**
 * Navigateur des tests : ne citer que les dépendances utiles au cas testé. Porte le nom du constructeur, qui n'a volontairement
 * aucune valeur par défaut (un oubli de câblage dans `MainActivity` doit empêcher la compilation, pas couper une fonction).
 */
@Suppress("TestFunctionName")
fun BrowserViewModel(
    initialUrl: String,
    bookmarks: BookmarksContract,
    onPageVisited: (String) -> Unit = {},
    hudHideDelay: () -> Duration? = { null },
    securityExceptions: SecurityExceptionsContract = FakeSecurityExceptions(),
    siteZooms: PageZoomContract = FakePageZoom(),
    defaultZoom: StateFlow<PageZoom> = MutableStateFlow(PageZoom.Default),
    pageVisits: PageVisitsContract = NoPageVisits,
    navigationModes: NavigationModeContract = FakeNavigationModes(),
): RealBrowserViewModel = RealBrowserViewModel(
    initialUrl, bookmarks, onPageVisited, hudHideDelay, securityExceptions, siteZooms, defaultZoom, pageVisits, navigationModes,
)
