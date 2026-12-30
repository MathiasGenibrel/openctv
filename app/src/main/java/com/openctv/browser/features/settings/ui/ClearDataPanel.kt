package com.openctv.browser.features.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.ListCheckRow
import com.openctv.browser.core.designsystem.OpenCtvButton
import com.openctv.browser.core.designsystem.OpenCtvButtonStyle
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvIcons
import com.openctv.browser.core.designsystem.appPluralStringResource
import com.openctv.browser.features.settings.domain.ClearDataSelection
import com.openctv.browser.features.settings.domain.ClearDataStep

/**
 * « Effacer les données » : une case par catégorie (toutes cochées à l'ouverture, focus initial sur la première), puis
 * le bouton d'action risquée, inactif et non focalisable quand rien n'est coché. Le focus ne se perd pas : le bouton
 * n'est atteignable que coché, et c'est l'écran qui ferme le panneau et rend le focus à la ligne une fois l'effacement fait.
 */
@Composable
internal fun ClearDataPanel(
    selection: ClearDataSelection,
    historyCount: Int?,
    recentSearchCount: Int?,
    onToggle: (ClearDataStep) -> Unit,
    onClear: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { firstFocus.requestFocus() }

    // padding après verticalScroll : l'anneau de focus et l'agrandissement des lignes ne sont jamais rognés.
    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        PanelTitle(stringResource(R.string.settings_clear_data_title))
        Text(
            text = stringResource(R.string.settings_clear_data_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = OpenCtvColors.OnSurfaceVariant,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ClearDataStep.entries.forEach { step ->
                ListCheckRow(
                    label = stringResource(step.labelRes()),
                    isChecked = step in selection,
                    onClick = { onToggle(step) },
                    supporting = clearStepSupporting(step, historyCount, recentSearchCount),
                    modifier = if (step == ClearDataStep.entries.first()) Modifier.focusRequester(firstFocus) else Modifier,
                )
            }
        }
        Text(
            text = stringResource(R.string.settings_clear_data_note),
            style = MaterialTheme.typography.bodyMedium,
            color = OpenCtvColors.OnSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp, bottom = 16.dp),
        )
        OpenCtvButton(onClick = onClear, style = OpenCtvButtonStyle.OutlineError, enabled = !selection.isEmpty) {
            Icon(OpenCtvIcons.DeleteSweep, contentDescription = null)
            Text(stringResource(R.string.settings_clear_data_action))
        }
        Text(
            text = stringResource(R.string.settings_clear_data_help),
            style = MaterialTheme.typography.labelLarge,
            color = OpenCtvColors.OnSurfaceVariant,
            modifier = Modifier.padding(top = 16.dp),
        )
    }
}

@Composable
private fun clearStepSupporting(step: ClearDataStep, historyCount: Int?, recentSearchCount: Int?): String? = when (step) {
    ClearDataStep.History -> historyCount?.let { appPluralStringResource(R.plurals.settings_clear_data_pages, it, it) }
    ClearDataStep.RecentSearches ->
        recentSearchCount?.let { appPluralStringResource(R.plurals.settings_clear_data_searches, it, it) }
    ClearDataStep.SiteData -> stringResource(R.string.settings_clear_data_site_data_hint)
    ClearDataStep.Cache -> stringResource(R.string.settings_clear_data_cache_hint)
}
