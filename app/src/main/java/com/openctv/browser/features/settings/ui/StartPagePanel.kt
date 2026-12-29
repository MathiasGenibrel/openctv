package com.openctv.browser.features.settings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.openctv.browser.R
import com.openctv.browser.core.designsystem.ListRadioRow
import com.openctv.browser.core.designsystem.OpenCtvColors
import com.openctv.browser.core.designsystem.OpenCtvShapes
import com.openctv.browser.core.designsystem.focusRing
import com.openctv.browser.features.settings.domain.StartPage

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StartPagePanel(
    state: SettingsUiState,
    onSelectStartPage: (StartPage) -> Unit,
    onSelectStartSite: (String) -> Unit,
) {
    val current = state.settings.startPage
    val homeFocus = remember { FocusRequester() }
    val lastPageFocus = remember { FocusRequester() }
    val siteFocus = remember { FocusRequester() }
    val addressFocus = remember { FocusRequester() }
    // Focus initial sur l'option sélectionnée (celle que l'utilisateur vient vérifier ou changer).
    LaunchedEffect(Unit) {
        when (current) {
            StartPage.Home -> homeFocus
            StartPage.LastPage -> lastPageFocus
            is StartPage.Site -> siteFocus
        }.requestFocus()
    }
    var address by remember { mutableStateOf("") }

    // padding après verticalScroll : marge dans le contenu défilant, pour que l'anneau de focus (5 dp) et
    // l'agrandissement des lignes ne soient jamais rognés par la zone de défilement.
    Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(8.dp)) {
        PanelTitle(stringResource(R.string.settings_start_page))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ListRadioRow(
                label = stringResource(R.string.settings_start_home),
                isSelected = current == StartPage.Home,
                onClick = { onSelectStartPage(StartPage.Home) },
                supporting = stringResource(R.string.settings_default_badge),
                modifier = Modifier.focusRequester(homeFocus),
            )
            ListRadioRow(
                label = stringResource(R.string.settings_start_last),
                isSelected = current == StartPage.LastPage,
                onClick = { onSelectStartPage(StartPage.LastPage) },
                modifier = Modifier.focusRequester(lastPageFocus),
            )
            val site = current as? StartPage.Site
            ListRadioRow(
                label = stringResource(R.string.settings_start_site),
                isSelected = site != null,
                // Sans site déjà choisi, il n'y a rien à valider : on amène à la saisie.
                onClick = { if (site == null) addressFocus.requestFocus() },
                supporting = site?.url ?: stringResource(R.string.settings_start_site_unset),
                modifier = Modifier.focusRequester(siteFocus),
            )
        }
        if (state.bookmarks.isNotEmpty()) {
            SectionLabel(stringResource(R.string.settings_start_from_bookmarks))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.bookmarks.forEach { bookmark ->
                    FocusableChip(
                        text = bookmark.title,
                        onClick = { onSelectStartSite(bookmark.url) },
                        isSelected = (current as? StartPage.Site)?.url == bookmark.url,
                    )
                }
            }
        }
        // Le refus prend la place du libellé, à hauteur égale : dessous, il sortirait du panneau dès deux rangées de
        // favoris, et rien n'y ferait défiler puisque le focus reste sur le champ.
        if (state.isSiteInputInvalid) {
            SectionLabel(stringResource(R.string.settings_start_address_invalid), color = OpenCtvColors.Error)
        } else {
            SectionLabel(stringResource(R.string.settings_start_type_address))
        }
        AddressField(
            value = address,
            onValueChange = { address = it },
            onDone = { onSelectStartSite(address) },
            modifier = Modifier.focusRequester(addressFocus),
        )
    }
}

/**
 * Champ d'adresse : se focalise comme un bouton (lecture seule, sans clavier) ; OK lance la saisie et ouvre le
 * clavier système, la validation (✓) le referme et rend le champ à la navigation au D-pad.
 */
@Composable
private fun AddressField(
    value: String,
    onValueChange: (String) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var isEditing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(isEditing) {
        if (isEditing) keyboard?.show() else keyboard?.hide()
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .focusRing(OpenCtvShapes.Medium)
            .background(OpenCtvColors.SurfaceContainerHighest, OpenCtvShapes.Medium)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            readOnly = !isEditing,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = OpenCtvColors.OnSurface),
            cursorBrush = SolidColor(OpenCtvColors.Primary),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                isEditing = false
                onDone()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { if (!it.isFocused) isEditing = false }
                .onPreviewKeyEvent { event ->
                    val isOkPress = event.key.isOk && event.type == KeyEventType.KeyDown
                    val shouldStartEditing = isOkPress && !isEditing
                    if (shouldStartEditing) isEditing = true
                    shouldStartEditing
                },
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(
                        stringResource(R.string.settings_start_address_hint),
                        style = MaterialTheme.typography.bodyLarge,
                        color = OpenCtvColors.OnSurfaceVariant,
                    )
                }
                inner()
            },
        )
    }
}

private val Key.isOk: Boolean
    get() = this == Key.DirectionCenter || this == Key.Enter || this == Key.NumPadEnter
