package com.openctv.browser.core.webview

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView

/**
 * Tour de molette de ([dx], [dy]) pixels de la vue au point ([x], [y]) : le moteur fait défiler la zone sous ce point.
 * Positif : vers la droite et vers le bas, comme `View.scrollBy`.
 */
internal fun WebView.sendWheel(x: Float, y: Float, dx: Float, dy: Float) {
    val configuration = ViewConfiguration.get(context)
    val properties = MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_MOUSE
    }
    val coords = MotionEvent.PointerCoords().apply {
        this.x = x
        this.y = y
        setAxisValue(MotionEvent.AXIS_HSCROLL, dx / configuration.scaledHorizontalScrollFactor)
        // Axe vertical d'Android inversé : positif = la molette pousse vers le haut.
        setAxisValue(MotionEvent.AXIS_VSCROLL, -dy / configuration.scaledVerticalScrollFactor)
    }
    val now = SystemClock.uptimeMillis()
    val wheel = MotionEvent.obtain(
        now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(properties), arrayOf(coords), 0, 0, 1f, 1f, 0, 0,
        InputDevice.SOURCE_MOUSE, 0,
    )
    dispatchGenericMotionEvent(wheel)
    wheel.recycle()
}
