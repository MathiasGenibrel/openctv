package com.openctv.browser.features.settings.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.ListGroup
import com.openctv.browser.core.designsystem.ListNavigationRow
import com.openctv.browser.core.designsystem.ListRow
import com.openctv.browser.core.designsystem.ListSwitchRow
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvIconButton
import com.openctv.browser.core.designsystem.OpenCtvIcons
import com.openctv.browser.core.designsystem.OpenCtvSnackbar
import com.openctv.browser.core.designsystem.OpenCtvTheme
import com.openctv.browser.core.designsystem.OverscanSafeArea
import com.openctv.browser.core.designsystem.SidePanelOverlay
import com.openctv.browser.core.designsystem.appPluralStringResource
import com.openctv.browser.core.security.SiteException
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.core.zoom.SiteZoom
import com.openctv.browser.core.zoom.percentAndWidthLabel
import com.openctv.browser.features.bookmarks.domain.Bookmark
import com.openctv.browser.features.settings.domain.ClearDataSelection
import com.openctv.browser.features.settings.domain.ClearDataStep
import com.openctv.browser.features.settings.domain.CursorSpeed
import com.openctv.browser.features.settings.domain.HudHideDelay
import com.openctv.browser.features.settings.domain.SearchEngine
import com.openctv.browser.features.settings.domain.Settings
import com.openctv.browser.features.settings.domain.StartPage
import java.time.Instant
import kotlinx.coroutines.delay

/** Écran Réglages. Retour ferme le sous-panneau ouvert, puis appelle [onClose] (accueil). */
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    filterLists: FilterListsStatus = FilterListsStatus(),
    onRefreshFilterLists: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    BackHandler { if (!viewModel.onBack()) onClose() }

    val actions = remember(viewModel, onClose, onRefreshFilterLists) {
        SettingsActions(
            onClose = onClose,
            onOpenPanel = viewModel::open,
            onClosePanel = viewModel::closePanel,
            onSelectStartPage = viewModel::selectStartPage,
            onSelectStartSite = viewModel::selectStartSite,
            onSelectSearchEngine = viewModel::selectSearchEngine,
            onSelectHudHideDelay = viewModel::selectHudHideDelay,
            onSelectCursorSpeed = viewModel::selectCursorSpeed,
            onSelectPageZoom = viewModel::selectPageZoom,
            onRemoveSiteZoom = viewModel::removeSiteZoom,
            onAdBlockChange = viewModel::setAdBlockEnabled,
            onCookieBannerChange = viewModel::setCookieBannerBlockEnabled,
            onRefreshFilterLists = onRefreshFilterLists,
            onRemoveSecurityException = viewModel::removeSecurityException,
            onToggleClearStep = viewModel::toggleClearStep,
            onClearData = viewModel::clearData,
            onClearOutcomeShown = viewModel::onClearOutcomeShown,
        )
    }
    SettingsContent(state = state, actions = actions, modifier = modifier, filterLists = filterLists)
}

/** Gestes de l'écran et de ses panneaux, sans valeur par défaut : un réglage non branché ne compile pas. */
private class SettingsActions(
    val onClose: () -> Unit,
    val onOpenPanel: (SettingsPanel) -> Unit,
    val onClosePanel: () -> Unit,
    val onSelectStartPage: (StartPage) -> Unit,
    val onSelectStartSite: (String) -> Unit,
    val onSelectSearchEngine: (SearchEngine) -> Unit,
    val onSelectHudHideDelay: (HudHideDelay) -> Unit,
    val onSelectCursorSpeed: (CursorSpeed) -> Unit,
    val onSelectPageZoom: (PageZoom) -> Unit,
    val onRemoveSiteZoom: (String) -> Unit,
    val onAdBlockChange: (Boolean) -> Unit,
    val onCookieBannerChange: (Boolean) -> Unit,
    val onRefreshFilterLists: () -> Unit,
    val onRemoveSecurityException: (SiteException) -> Unit,
    val onToggleClearStep: (ClearDataStep) -> Unit,
    val onClearData: () -> Unit,
    val onClearOutcomeShown: () -> Unit,
)

@Composable
private fun SettingsContent(
    state: SettingsUiState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    filterLists: FilterListsStatus = FilterListsStatus(),
) {
    val rowFocus = remember { SettingsPanel.entries.associateWith { FocusRequester() } }
    val isPanelOpen = state.openPanel != null

    // Focus initial sur la première ligne ; à la fermeture d'un panneau, retour sur la ligne qui l'a ouvert.
    var lastOpenedPanel by remember { mutableStateOf(SettingsPanel.StartPage) }
    state.openPanel?.let { lastOpenedPanel = it }
    LaunchedEffect(isPanelOpen) {
        if (!isPanelOpen) rowFocus.getValue(lastOpenedPanel).requestFocus()
    }

    Box(modifier = modifier.fillMaxSize().background(OpenCtvColors.Surface)) {
        OverscanSafeArea {
            // Pas de `focusProperties { canFocus = … }` ici : à `true`, il rendrait focalisable le conteneur défilant
            // de la liste, qui prendrait alors le focus au premier Retour (cf. conventions, « Spécifique TV »).
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(48.dp),
            ) {
                IntroColumn(failure = state.storageFailure(), onClose = actions.onClose, modifier = Modifier.weight(0.4f))
                SettingsList(
                    settings = state.settings,
                    securityExceptionCount = state.securityExceptions.size.takeUnless { state.areSecurityExceptionsUnreadable },
                    rowFocus = rowFocus,
                    actions = actions,
                    filterLists = filterLists,
                    modifier = Modifier.weight(0.6f),
                )
            }
        }
        // Panneau ouvert : surcouche modale, le D-pad ne peut pas en sortir vers la liste restée dessous.
        state.openPanel?.let { panel ->
            SidePanelOverlay(onDismiss = actions.onClosePanel) { PanelContent(panel, state, actions) }
        }
        state.clearOutcome?.let { outcome ->
            val message = clearOutcomeMessage(outcome)
            LaunchedEffect(outcome) {
                delay(OutcomeDurationMillis)
                actions.onClearOutcomeShown()
            }
            // Non focalisable : le focus reste sur la ligne des Réglages.
            OpenCtvSnackbar(text = message, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 48.dp))
        }
    }
}

private const val OutcomeDurationMillis = 4_000L

@Composable
private fun clearOutcomeMessage(outcome: ClearOutcome): String = when (outcome) {
    ClearOutcome.Done -> stringResource(R.string.settings_clear_data_done)
    ClearOutcome.DoneExceptServiceWorkers -> stringResource(R.string.settings_clear_data_partial)
    is ClearOutcome.Failed -> {
        val names = outcome.steps.map { stringResource(it.labelRes()).lowercase() }
        stringResource(R.string.settings_clear_data_failed, names.joinToString(", "))
    }
}

/** Message d'échec du stockage affiché sous le titre, `null` si tout va bien. L'échec du dernier geste passe d'abord. */
private fun SettingsUiState.storageFailure(): Int? = when {
    isSaveFailed -> R.string.settings_save_failed
    isUnreadable -> R.string.settings_unreadable
    else -> null
}

@Composable
private fun IntroColumn(failure: Int?, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
        OpenCtvIconButton(
            icon = OpenCtvIcons.ArrowBack,
            contentDescription = stringResource(R.string.settings_back),
            onClick = onClose,
        )
        Spacer(Modifier.height(32.dp))
        Text(
            text = stringResource(R.string.settings_title),
            style = MaterialTheme.typography.displaySmall,
            color = OpenCtvColors.OnSurface,
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = stringResource(R.string.settings_privacy_intro),
            style = MaterialTheme.typography.bodyLarge,
            color = OpenCtvColors.OnSurfaceVariant,
        )
        if (failure != null) {
            Spacer(Modifier.height(16.dp))
            Text(
                text = stringResource(failure),
                style = MaterialTheme.typography.bodyLarge,
                color = OpenCtvColors.Error,
            )
        }
    }
}

@Composable
private fun SettingsList(
    settings: Settings,
    securityExceptionCount: Int?,
    rowFocus: Map<SettingsPanel, FocusRequester>,
    actions: SettingsActions,
    filterLists: FilterListsStatus,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        ListGroup {
            ListNavigationRow(
                icon = OpenCtvIcons.Home,
                label = stringResource(R.string.settings_start_page),
                value = startPageSummary(settings.startPage),
                onClick = { actions.onOpenPanel(SettingsPanel.StartPage) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.StartPage)),
            )
            ListNavigationRow(
                icon = OpenCtvIcons.TravelExplore,
                label = stringResource(R.string.settings_search_engine),
                value = settings.searchEngine.displayName,
                onClick = { actions.onOpenPanel(SettingsPanel.SearchEngine) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.SearchEngine)),
            )
        }
        ListGroup {
            ListNavigationRow(
                icon = OpenCtvIcons.Timer,
                label = stringResource(R.string.settings_hud_hide_delay),
                value = stringResource(settings.hudHideDelay.labelRes()),
                onClick = { actions.onOpenPanel(SettingsPanel.HudHideDelay) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.HudHideDelay)),
            )
            ListNavigationRow(
                icon = OpenCtvIcons.Speed,
                label = stringResource(R.string.settings_cursor_speed),
                value = stringResource(settings.cursorSpeed.labelRes()),
                onClick = { actions.onOpenPanel(SettingsPanel.CursorSpeed) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.CursorSpeed)),
            )
            ListNavigationRow(
                icon = OpenCtvIcons.ZoomIn,
                label = stringResource(R.string.settings_page_zoom),
                value = settings.pageZoom.percentAndWidthLabel(),
                onClick = { actions.onOpenPanel(SettingsPanel.PageZoom) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.PageZoom)),
            )
        }
        ListGroup {
            val adBlockValue = if (settings.isAdBlockEnabled) R.string.settings_ad_block_on else R.string.settings_ad_block_off
            ListSwitchRow(
                icon = OpenCtvIcons.Shield,
                label = stringResource(R.string.settings_ad_block),
                supporting = stringResource(adBlockValue),
                isChecked = settings.isAdBlockEnabled,
                onClick = { actions.onAdBlockChange(!settings.isAdBlockEnabled) },
            )
            // Les bandeaux sont masqués par le bloqueur : coupé globalement, le réglage est inactif et sort du parcours.
            val isCookieBannerEditable = settings.isAdBlockEnabled
            val cookieBannerValue = when {
                !isCookieBannerEditable -> R.string.settings_cookie_banners_inactive
                settings.isCookieBannerBlockEnabled -> R.string.settings_cookie_banners_on
                else -> R.string.settings_cookie_banners_off
            }
            ListSwitchRow(
                icon = OpenCtvIcons.Cookie,
                label = stringResource(R.string.settings_cookie_banners),
                supporting = stringResource(cookieBannerValue),
                isChecked = settings.isCookieBannerBlockEnabled && isCookieBannerEditable,
                onClick = { if (isCookieBannerEditable) actions.onCookieBannerChange(!settings.isCookieBannerBlockEnabled) },
                // Jamais `canFocus = true` : seulement le retrait du focus de la ligne elle-même.
                modifier = Modifier.focusProperties { if (!isCookieBannerEditable) canFocus = false },
            )
            // OK = mettre à jour maintenant ; sans effet pendant une mise à jour (le focus reste sur la ligne).
            ListRow(
                icon = OpenCtvIcons.FilterList,
                label = stringResource(R.string.settings_filter_lists),
                supporting = filterListsSummary(filterLists),
                onClick = { if (!filterLists.isUpdating) actions.onRefreshFilterLists() },
            )
        }
        ListGroup {
            ListNavigationRow(
                icon = OpenCtvIcons.Lock,
                label = stringResource(R.string.settings_security_exceptions),
                value = securityExceptionsSummary(securityExceptionCount),
                onClick = { actions.onOpenPanel(SettingsPanel.SecurityExceptions) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.SecurityExceptions)),
            )
            ListNavigationRow(
                icon = OpenCtvIcons.DeleteSweep,
                label = stringResource(R.string.settings_clear_data),
                value = stringResource(R.string.settings_clear_data_summary),
                onClick = { actions.onOpenPanel(SettingsPanel.ClearData) },
                modifier = Modifier.focusRequester(rowFocus.getValue(SettingsPanel.ClearData)),
            )
        }
    }
}

@Composable
private fun filterListsSummary(status: FilterListsStatus): String {
    val freshness = when (val summary = status.summary(Instant.now())) {
        FilterListsSummary.Updating -> stringResource(R.string.settings_filter_lists_updating)
        FilterListsSummary.Failed -> stringResource(R.string.settings_filter_lists_failed)
        FilterListsSummary.Never -> stringResource(R.string.settings_filter_lists_never)
        FilterListsSummary.Today -> stringResource(R.string.settings_filter_lists_today)
        is FilterListsSummary.DaysAgo ->
            appPluralStringResource(R.plurals.settings_filter_lists_days_ago, summary.days, summary.days)
    }
    return stringResource(R.string.settings_filter_lists_summary, freshness)
}

/** [count] vaut `null` quand les exceptions sont illisibles : « Aucune » serait faux. */
@Composable
private fun securityExceptionsSummary(count: Int?): String = when (count) {
    null -> stringResource(R.string.settings_security_exceptions_unreadable_short)
    0 -> stringResource(R.string.settings_security_exceptions_none)
    else -> appPluralStringResource(R.plurals.settings_security_exceptions_count, count, count)
}

@Composable
private fun startPageSummary(page: StartPage): String = when (page) {
    is StartPage.Site -> stringResource(R.string.settings_start_site) + " : " + page.url.removePrefix("https://").removePrefix("http://")
    else -> stringResource(page.labelRes())
}

@Composable
private fun PanelContent(panel: SettingsPanel, state: SettingsUiState, actions: SettingsActions) {
    val settings = state.settings
    val default = stringResource(R.string.settings_default_badge)
    when (panel) {
        SettingsPanel.StartPage -> StartPagePanel(state, actions.onSelectStartPage, actions.onSelectStartSite)
        SettingsPanel.SearchEngine -> PanelOptions(
            title = stringResource(R.string.settings_search_engine),
            options = SearchEngine.entries,
            selected = settings.searchEngine,
            label = { it.displayName },
            supporting = { engine ->
                listOfNotNull(
                    default.takeIf { engine == SearchEngine.Default },
                    stringResource(R.string.settings_no_tracking).takeIf { engine.isTrackingFree },
                ).joinToString(" · ").ifEmpty { null }
            },
            onSelect = actions.onSelectSearchEngine,
        )
        SettingsPanel.HudHideDelay -> PanelOptions(
            title = stringResource(R.string.settings_hud_hide_delay),
            options = HudHideDelay.entries,
            selected = settings.hudHideDelay,
            label = { stringResource(it.labelRes()) },
            supporting = { option -> default.takeIf { option == HudHideDelay.Default } },
            onSelect = actions.onSelectHudHideDelay,
        )
        SettingsPanel.SecurityExceptions -> SecurityExceptionsPanel(
            exceptions = state.securityExceptions,
            isUnreadable = state.areSecurityExceptionsUnreadable,
            onRemove = actions.onRemoveSecurityException,
            onClose = actions.onClosePanel,
        )
        SettingsPanel.ClearData -> ClearDataPanel(
            selection = state.clearSelection,
            historyCount = state.historyCount,
            recentSearchCount = state.recentSearchCount,
            onToggle = actions.onToggleClearStep,
            onClear = actions.onClearData,
        )
        SettingsPanel.PageZoom -> PageZoomPanel(
            selected = settings.pageZoom,
            siteZooms = state.siteZooms,
            areSiteZoomsUnreadable = state.areSiteZoomsUnreadable,
            onSelect = actions.onSelectPageZoom,
            onRemoveSite = actions.onRemoveSiteZoom,
        )
        SettingsPanel.CursorSpeed -> PanelOptions(
            title = stringResource(R.string.settings_cursor_speed),
            options = CursorSpeed.entries,
            selected = settings.cursorSpeed,
            label = { stringResource(it.labelRes()) },
            supporting = { option -> default.takeIf { option == CursorSpeed.Default } },
            onSelect = actions.onSelectCursorSpeed,
        )
    }
}

private val PreviewActions = SettingsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})

private val PreviewBookmarks = listOf(
    Bookmark("https://arte.tv", "Arte", Instant.EPOCH),
    Bookmark("https://wikipedia.org", "Wikipedia", Instant.EPOCH),
)

@Preview(device = Devices.TV_1080p)
@Composable
private fun SettingsPreview() {
    OpenCtvTheme {
        SettingsContent(
            state = SettingsUiState(bookmarks = PreviewBookmarks),
            actions = PreviewActions,
        )
    }
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun SettingsPageZoomPanelPreview() {
    OpenCtvTheme {
        SettingsContent(
            state = SettingsUiState(
                settings = Settings(pageZoom = PageZoom.ThreeQuarters),
                siteZooms = listOf(SiteZoom("gitlab-dashboard.tools.internal", PageZoom.Half), SiteZoom("arte.tv", PageZoom.TwoThirds)),
                openPanel = SettingsPanel.PageZoom,
            ),
            actions = PreviewActions,
        )
    }
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun SettingsStartPagePanelPreview() {
    OpenCtvTheme {
        SettingsContent(
            state = SettingsUiState(
                settings = Settings(startPage = StartPage.Site("https://arte.tv")),
                bookmarks = PreviewBookmarks,
                openPanel = SettingsPanel.StartPage,
            ),
            actions = PreviewActions,
        )
    }
}

/** Adresse refusée avec deux rangées de favoris : le contenu dépasse la hauteur du panneau. */
@Preview(device = Devices.TV_1080p)
@Composable
private fun SettingsStartPageRefusedPreview() {
    OpenCtvTheme {
        SettingsContent(
            state = SettingsUiState(
                bookmarks = listOf("Arte", "Wikipedia", "Le Monde", "France Info", "YouTube", "Marmiton")
                    .map { Bookmark("https://example.org/$it", it, Instant.EPOCH) },
                openPanel = SettingsPanel.StartPage,
                isSiteInputInvalid = true,
            ),
            actions = PreviewActions,
        )
    }
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun SettingsClearDataPanelPreview() {
    OpenCtvTheme {
        SettingsContent(
            state = SettingsUiState(
                openPanel = SettingsPanel.ClearData,
                historyCount = 128,
                recentSearchCount = 7,
                clearSelection = ClearDataSelection(setOf(ClearDataStep.History, ClearDataStep.Cache)),
            ),
            actions = PreviewActions,
        )
    }
}
