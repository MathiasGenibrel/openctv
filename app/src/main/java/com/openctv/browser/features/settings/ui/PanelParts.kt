package com.openctv.browser.features.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.openctv.browser.core.designsystem.ListRadioOptions
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.focusRingBorder

/** Liste de radios : le focus initial est sur l'option sélectionnée. */
@Composable
internal fun <T> PanelOptions(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    supporting: @Composable (T) -> String?,
    onSelect: (T) -> Unit,
) {
    PanelTitle(title)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ListRadioOptions(options, selected, label, supporting, onSelect)
    }
}

@Composable
internal fun PanelTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.headlineSmall,
        color = OpenCtvColors.OnSurface,
        modifier = Modifier.padding(bottom = 16.dp),
    )
}

@Composable
internal fun SectionLabel(text: String, color: Color = OpenCtvColors.OnSurfaceVariant) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = color,
        modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
    )
}

/** Puce d'un panneau : favori proposé comme page de démarrage, site qui a son propre zoom. */
@Composable
internal fun FocusableChip(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, isSelected: Boolean = false) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(shape = CircleShape, focusedShape = CircleShape),
        border = ClickableSurfaceDefaults.border(focusedBorder = focusRingBorder(CircleShape)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (isSelected) OpenCtvColors.SecondaryContainer else OpenCtvColors.SurfaceContainerHighest,
            contentColor = if (isSelected) OpenCtvColors.OnSecondaryContainer else OpenCtvColors.OnSurface,
            focusedContainerColor = OpenCtvColors.PrimaryContainer,
            focusedContentColor = OpenCtvColors.OnPrimaryContainer,
        ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
