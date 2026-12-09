// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.util.Locale

/**
 * Zoom and pan of the live picture on the viewer (0.9.1, viewer only). The picture fills the frame's width at 1×;
 * [scale] goes from 1 to [maxScale]; [offX]/[offY] (frame pixels, always ≤ 0) say where the zoomed picture's
 * top-left corner sits, kept so the picture always covers the whole frame (no empty edges).
 */
class ZoomPan(val maxScale: Float = 4f) {
    var scale = 1f; private set
    var offX = 0f; private set
    var offY = 0f; private set

    val zoomed: Boolean get() = scale > 1.001f

    /** Pinch by [factor] around the fingers' midpoint ([focusX], [focusY]): that spot stays under the fingers. */
    fun pinch(factor: Float, focusX: Float, focusY: Float, viewW: Float, viewH: Float) {
        if (factor.isNaN() || factor <= 0f) return
        val next = (scale * factor).coerceIn(1f, maxScale)
        val contentX = (focusX - offX) / scale
        val contentY = (focusY - offY) / scale
        scale = next
        offX = focusX - contentX * scale
        offY = focusY - contentY * scale
        reclamp(viewW, viewH)
    }

    /** One-finger move while zoomed; does nothing at 1× (the screen scrolls instead). */
    fun drag(dx: Float, dy: Float, viewW: Float, viewH: Float) {
        if (!zoomed) return
        offX += dx; offY += dy
        reclamp(viewW, viewH)
    }

    /** Keeps the picture covering a [viewW]×[viewH] frame (also after the phone turned). */
    fun reclamp(viewW: Float, viewH: Float) {
        offX = clampOff(offX, viewW)
        offY = clampOff(offY, viewH)
    }

    fun reset() { scale = 1f; offX = 0f; offY = 0f }

    fun label(): String? = if (zoomed) String.format(Locale.US, "%.1f×", scale) else null

    private fun clampOff(off: Float, size: Float): Float {
        if (size <= 0f || off.isNaN()) return 0f
        return off.coerceIn(size * (1f - scale), 0f)
    }
}
