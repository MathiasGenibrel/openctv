package com.openctv.browser.core.designsystem

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/**
 * Petit panneau centré sur l'écran assombri, resté vivant dessous. Il piège le focus ([focusTrap]) et Retour appelle
 * [onDismiss] ; l'appelant place le focus initial sur un élément du contenu, l'action sans risque. [modifier] s'applique
 * avant le piège à focus : c'est là que se pose [ignoresOpeningKey].
 */
@Composable
fun ModalDialog(
    onDismiss: () -> Unit,
    width: Dp,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(modifier.fillMaxSize().focusTrap(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().background(OpenCtvColors.Scrim.copy(alpha = 0.6f)))
        Column(
            modifier = Modifier
                .width(width)
                .background(OpenCtvColors.SurfaceContainerHigh, OpenCtvShapes.ExtraLarge)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Preview(device = Devices.TV_1080p)
@Composable
private fun ModalDialogPreview() {
    OpenCtvTheme {
        ModalDialog(onDismiss = {}, width = 360.dp) {
            Text("Arte", style = MaterialTheme.typography.headlineSmall, color = OpenCtvColors.OnSurface)
            OpenCtvButton(onClick = {}) { Text("Ouvrir") }
        }
    }
}
