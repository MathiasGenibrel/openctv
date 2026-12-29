package com.openctv.browser.features.search.ui

import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange

/**
 * Où va le focus quand [event] arrive dans le champ de saisie, clavier fermé ; `null` : la touche reste au champ. Il garde
 * Gauche et Droite pour son curseur de texte, même au bout : sans cette règle, « Effacer » et Retour seraient hors d'atteinte.
 * Une touche maintenue parcourt le texte sans sortir du champ.
 */
internal fun fieldExitOf(event: KeyEvent, selection: TextRange, textLength: Int): FocusDirection? {
    val isFirstPress = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
    if (!isFirstPress || !selection.collapsed) return null
    val isAtStart = selection.start == 0
    val isAtEnd = selection.start == textLength
    return when (event.key) {
        Key.DirectionLeft -> FocusDirection.Left.takeIf { isAtStart }
        Key.DirectionRight -> FocusDirection.Right.takeIf { isAtEnd }
        else -> null
    }
}
