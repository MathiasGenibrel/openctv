package com.openctv.browser.core.designsystem

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange

/**
 * Où va le focus quand [event] arrive dans un champ de saisie d'une seule ligne, clavier fermé ; `null` : la touche reste au
 * champ. Compose ne déplace lui-même le focus que pour certaines télécommandes. Pour les autres :
 * - Haut et Bas quittent toujours le champ, qui garderait la touche sans rien en faire ;
 * - Gauche et Droite servent au curseur de texte et ne sortent qu'au bout : sans cette règle, « Effacer » et Retour seraient
 *   hors d'atteinte. Maintenues, elles parcourent le texte sans sortir du champ.
 */
internal fun fieldExitOf(event: KeyEvent, selection: TextRange, textLength: Int): FocusDirection? {
    if (event.type != KeyEventType.KeyDown) return null
    return verticalExitOf(event.key) ?: horizontalExitOf(event, selection, textLength)
}

private fun verticalExitOf(key: Key): FocusDirection? = when (key) {
    Key.DirectionUp -> FocusDirection.Up
    Key.DirectionDown -> FocusDirection.Down
    else -> null
}

private fun horizontalExitOf(event: KeyEvent, selection: TextRange, textLength: Int): FocusDirection? {
    val isHeld = event.nativeKeyEvent.repeatCount > 0
    if (isHeld || !selection.collapsed) return null
    val isAtStart = selection.start == 0
    val isAtEnd = selection.start == textLength
    return when (event.key) {
        Key.DirectionLeft -> FocusDirection.Left.takeIf { isAtStart }
        Key.DirectionRight -> FocusDirection.Right.takeIf { isAtEnd }
        else -> null
    }
}
