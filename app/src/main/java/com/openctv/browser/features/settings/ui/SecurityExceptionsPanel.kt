package com.openctv.browser.features.settings.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.InsecurityMark
import com.openctv.browser.core.designsystem.ListRow
import com.openctv.browser.core.designsystem.OpenCtvButton
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvIcons
import com.openctv.browser.core.designsystem.breakableHost
import com.openctv.browser.core.designsystem.indexAfterRemoval
import com.openctv.browser.core.security.CertificateFingerprint
import com.openctv.browser.core.security.SiteException

/**
 * Exceptions de sécurité mémorisées : OK sur une ligne la retire. Le focus ne se perd jamais : après un retrait
 * il passe à la ligne qui prend sa place (ou la précédente) ; sans plus aucune exception, au bouton Fermer.
 */
@Composable
internal fun SecurityExceptionsPanel(
    exceptions: List<SiteException>,
    isUnreadable: Boolean,
    onRemove: (SiteException) -> Unit,
    onClose: () -> Unit,
) {
    val rowFocus = remember { mutableMapOf<SiteException, FocusRequester>() }
    val closeFocus = remember { FocusRequester() }
    var focusIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(exceptions) {
        val target = indexAfterRemoval(removed = focusIndex, newSize = exceptions.size)
            ?.let { rowFocus.getOrPut(exceptions[it]) { FocusRequester() } }
            ?: closeFocus
        runCatching { target.requestFocus() }
    }

    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        PanelTitle(stringResource(R.string.settings_security_exceptions))
        if (exceptions.isEmpty()) {
            val explanation =
                if (isUnreadable) R.string.settings_security_exceptions_unreadable else R.string.settings_security_exceptions_empty
            Text(
                text = stringResource(explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = OpenCtvColors.OnSurfaceVariant,
            )
            Spacer(Modifier.height(16.dp))
            OpenCtvButton(onClick = onClose, modifier = Modifier.focusRequester(closeFocus)) {
                Text(stringResource(R.string.settings_security_exceptions_close))
            }
        } else {
            Text(
                text = stringResource(R.string.settings_security_exceptions_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = OpenCtvColors.OnSurfaceVariant,
                modifier = Modifier.padding(bottom = 12.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                exceptions.forEachIndexed { index, exception ->
                    val mark = exception.mark()
                    ListRow(
                        icon = mark?.icon ?: OpenCtvIcons.SmartDisplay,
                        iconTint = mark?.color ?: Color.Unspecified,
                        label = breakableHost(exception.host),
                        supporting = securityExceptionKind(exception),
                        onClick = {
                            focusIndex = index
                            onRemove(exception)
                        },
                        modifier = Modifier.focusRequester(rowFocus.getOrPut(exception) { FocusRequester() }),
                        trailing = { Icon(OpenCtvIcons.Delete, contentDescription = null) },
                    )
                }
            }
        }
    }
}

/** Marque d'un risque accepté ; la vidéo protégée n'en est pas un : son icône garde la couleur de la ligne. */
private fun SiteException.mark(): InsecurityMark? = when (this) {
    is SiteException.Http -> InsecurityMark.Http
    is SiteException.Certificate -> InsecurityMark.Certificate
    is SiteException.ProtectedMedia -> null
}

@Composable
private fun securityExceptionKind(exception: SiteException): String = when (exception) {
    is SiteException.Http -> stringResource(R.string.settings_security_exception_http)
    is SiteException.Certificate ->
        stringResource(R.string.settings_security_exception_certificate, CertificateFingerprint.abbreviated(exception.fingerprint))
    is SiteException.ProtectedMedia -> stringResource(R.string.settings_security_exception_protected_media)
}
