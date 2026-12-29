package com.openctv.browser.core.webview

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View

/**
 * Tap d'un doigt au centre de la vue d'un lecteur plein écran, comme un clic du curseur : le lecteur affiche ses commandes ou
 * bascule la lecture. Aucun JavaScript, donc possible même quand il est dans le cadre d'un autre site ([MediaCommand]).
 */
fun View.tapCenter() {
    val now = SystemClock.uptimeMillis()
    val properties = MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
    }
    val coords = MotionEvent.PointerCoords().apply {
        x = width / 2f
        y = height / 2f
        pressure = 1f
        size = 1f
    }
    listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP).forEach { action ->
        val event = MotionEvent.obtain(
            now, now, action, 1, arrayOf(properties), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        dispatchTouchEvent(event)
        event.recycle()
    }
}
