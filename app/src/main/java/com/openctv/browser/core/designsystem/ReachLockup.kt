package com.openctv.browser.core.designsystem

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import com.openctv.browser.R

/**
 * Verrouillage Reach (symbole et nom, 149 × 36 dp). Le nom fait partie du dessin : la description le donne au
 * lecteur d'écran. Rien n'y est focalisable.
 */
@Composable
fun ReachLockup(modifier: Modifier = Modifier) {
    Icon(
        painter = painterResource(R.drawable.ic_lockup),
        contentDescription = stringResource(R.string.app_name),
        tint = OpenCtvColors.Primary,
        modifier = modifier.size(width = 149.dp, height = 36.dp),
    )
}

@Preview(device = Devices.TV_1080p, showBackground = true, backgroundColor = 0xFF141218)
@Composable
private fun ReachLockupPreview() {
    OpenCtvTheme { ReachLockup() }
}
