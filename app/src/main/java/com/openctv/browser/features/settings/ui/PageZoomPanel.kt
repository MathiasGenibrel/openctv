package com.openctv.browser.features.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.ListRadioRow
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.indexAfterRemoval
import com.openctv.browser.core.zoom.PageZoom
import com.openctv.browser.core.zoom.SiteZoom
import com.openctv.browser.core.zoom.percentLabel
import com.openctv.browser.core.zoom.widthLabel

/**
 * Zoom des pages : niveau par défaut (radios, focus initial sur le niveau choisi) puis une puce par site qui a
 * son propre zoom, dont OK retire le zoom. Le focus ne se perd jamais : après un retrait il passe à la puce qui
 * prend la place de la puce retirée (ou la précédente), sans plus aucune puce au niveau choisi.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PageZoomPanel(
    selected: PageZoom,
    siteZooms: List<SiteZoom>,
    areSiteZoomsUnreadable: Boolean,
    onSelect: (PageZoom) -> Unit,
    onRemoveSite: (String) -> Unit,
) {
    val levelFocus = remember { PageZoom.entries.associateWith { FocusRequester() } }
    val chipFocus = remember { mutableMapOf<String, FocusRequester>() }
    var removedIndex by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(Unit) { levelFocus.getValue(selected).requestFocus() }
    LaunchedEffect(siteZooms) {
        val index = removedIndex ?: return@LaunchedEffect
        removedIndex = null
        val next = indexAfterRemoval(removed = index, newSize = siteZooms.size)
            ?.let { chipFocus.getOrPut(siteZooms[it].host) { FocusRequester() } }
            ?: levelFocus.getValue(selected)
        runCatching { next.requestFocus() }
    }

    val defaultBadge = stringResource(R.string.settings_default_badge)
    // padding après verticalScroll : l'anneau de focus et l'agrandissement des lignes ne sont jamais rognés.
    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        PanelTitle(stringResource(R.string.settings_page_zoom))
        Text(
            text = stringResource(R.string.settings_page_zoom_default_title),
            style = MaterialTheme.typography.labelLarge,
            color = OpenCtvColors.OnSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PageZoom.entries.forEach { zoom ->
                ListRadioRow(
                    label = zoom.percentLabel(),
                    isSelected = zoom == selected,
                    onClick = { onSelect(zoom) },
                    supporting = zoom.widthLabel(),
                    trailingText = defaultBadge.takeIf { zoom == PageZoom.Default },
                    modifier = Modifier.focusRequester(levelFocus.getValue(zoom)),
                )
            }
        }
        SectionLabel(stringResource(R.string.settings_page_zoom_sites))
        if (siteZooms.isEmpty()) {
            val explanation =
                if (areSiteZoomsUnreadable) R.string.settings_page_zoom_sites_unreadable else R.string.settings_page_zoom_sites_none
            Text(
                text = stringResource(explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = OpenCtvColors.OnSurfaceVariant,
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                siteZooms.forEachIndexed { index, site ->
                    FocusableChip(
                        text = stringResource(R.string.settings_page_zoom_site_chip, site.host, site.zoom.percent),
                        onClick = {
                            removedIndex = index
                            onRemoveSite(site.host)
                        },
                        modifier = Modifier.focusRequester(chipFocus.getOrPut(site.host) { FocusRequester() }),
                    )
                }
            }
        }
    }
}
