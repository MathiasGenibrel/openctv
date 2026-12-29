package com.openctv.browser.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentDataType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDataType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text

/** À qui est le texte d'un [DpadTextField]. */
enum class FieldPrivacy {
    /** Texte ordinaire : le clavier peut le suggérer. */
    None,

    /** Identifiant, affiché : ni le clavier (il le traite comme un mot de passe) ni le remplissage automatique ne le retiennent. */
    Private,

    /** [Private], et masqué à l'écran. */
    Masked,
}

/**
 * Champ de saisie d'un panneau : se focalise comme un bouton (lecture seule, sans clavier) ; OK lance la saisie et ouvre le
 * clavier système, la validation (✓, [onDone]) le referme et rend le champ à la navigation au D-pad.
 */
@Composable
fun DpadTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Done,
    privacy: FieldPrivacy = FieldPrivacy.None,
) {
    var isEditing by remember { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(isEditing) {
        if (isEditing) keyboard?.show() else keyboard?.hide()
    }
    val isPrivate = privacy != FieldPrivacy.None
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
            visualTransformation = if (privacy == FieldPrivacy.Masked) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (isPrivate) KeyboardType.Password else keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(onAny = {
                isEditing = false
                // Tout de suite : [onDone] peut fermer le panneau, donc ce champ, avant l'effet ci-dessus.
                keyboard?.hide()
                onDone()
            }),
            modifier = Modifier
                .fillMaxWidth()
                .semantics { if (isPrivate) contentDataType = ContentDataType.None }
                .onFocusChanged { if (!it.isFocused) isEditing = false }
                .onPreviewKeyEvent { event ->
                    if (event.opensKeyboard(isEditing)) {
                        // Clavier fermé par Retour en cours de saisie : OK le rouvre.
                        if (isEditing) keyboard?.show() else isEditing = true
                        return@onPreviewKeyEvent true
                    }
                    val exit = verticalExitOf(event) ?: fieldExitOf(event, value.selection, value.text.length)
                    exit?.let(focusManager::moveFocus) ?: false
                },
            decorationBox = { inner ->
                if (value.text.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodyLarge,
                        color = OpenCtvColors.OnSurfaceVariant,
                    )
                }
                inner()
            },
        )
    }
}

/** OK ouvre le clavier. Entrée aussi, sauf pendant la saisie : elle y valide le champ (clavier physique). */
private fun KeyEvent.opensKeyboard(isEditing: Boolean): Boolean {
    val isEnter = key == Key.Enter || key == Key.NumPadEnter
    val isOk = key == Key.DirectionCenter || (isEnter && !isEditing)
    return isOk && type == KeyEventType.KeyDown
}

/**
 * Haut et Bas quittent toujours un champ d'une seule ligne. Compose ne le fait que pour certaines télécommandes : pour les
 * autres, le champ garderait la touche sans rien en faire.
 */
private fun verticalExitOf(event: KeyEvent): FocusDirection? {
    if (event.type != KeyEventType.KeyDown) return null
    return when (event.key) {
        Key.DirectionUp -> FocusDirection.Up
        Key.DirectionDown -> FocusDirection.Down
        else -> null
    }
}
