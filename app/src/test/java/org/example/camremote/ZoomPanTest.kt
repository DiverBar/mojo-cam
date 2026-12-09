// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoomPanTest {
    private val w = 400f
    private val h = 300f
    private fun near(e: Float, a: Float) = assertEquals(e, a, 0.01f)

    @Test fun startsWhole() {
        val z = ZoomPan()
        near(1f, z.scale); near(0f, z.offX); near(0f, z.offY)
        assertFalse(z.zoomed); assertNull(z.label())
    }

    @Test fun pinchLimits() {
        val z = ZoomPan()
        z.pinch(10f, 200f, 150f, w, h); near(4f, z.scale)
        z.pinch(0.01f, 200f, 150f, w, h); near(1f, z.scale); near(0f, z.offX); near(0f, z.offY)
    }

    @Test fun pinchKeepsFocusPoint() {
        val z = ZoomPan()
        z.pinch(2f, 100f, 50f, w, h)
        near(2f, z.scale); near(-100f, z.offX); near(-50f, z.offY)
        // the content point under the fingers is still (100, 50)
        near(100f, (100f - z.offX) / z.scale); near(50f, (50f - z.offY) / z.scale)
    }

    @Test fun dragClamped() {
        val z = ZoomPan()
        z.pinch(2f, 0f, 0f, w, h)
        z.drag(50f, 50f, w, h); near(0f, z.offX); near(0f, z.offY)          // no empty space at left/top
        z.drag(-1000f, -1000f, w, h); near(-400f, z.offX); near(-300f, z.offY)  // nor at right/bottom
    }

    @Test fun noDragAt1x() {
        val z = ZoomPan()
        z.drag(-50f, -50f, w, h); near(0f, z.offX); near(0f, z.offY)
    }

    @Test fun reclampOnNewSize() {   // the phone turned while zoomed
        val z = ZoomPan()
        z.pinch(2f, 0f, 0f, w, h); z.drag(-1000f, -1000f, w, h)
        z.reclamp(300f, 400f)
        assertTrue(z.offX in -300f..0f); assertTrue(z.offY in -400f..0f)
    }

    @Test fun zeroSizeIsSafe() {   // before the first layout
        val z = ZoomPan()
        z.pinch(2f, 10f, 10f, 0f, 0f); z.drag(-5f, -5f, 0f, 0f); z.reclamp(0f, 0f)
        assertFalse(z.offX.isNaN() || z.offY.isNaN() || z.scale.isNaN())
        assertTrue(z.scale in 1f..4f); near(0f, z.offX); near(0f, z.offY)
    }

    @Test fun doubleTapReset() {
        val z = ZoomPan()
        z.pinch(3f, 100f, 100f, w, h); z.reset()
        near(1f, z.scale); near(0f, z.offX); near(0f, z.offY); assertFalse(z.zoomed)
    }

    @Test fun label() {
        val z = ZoomPan()
        z.pinch(2f, 0f, 0f, w, h)
        assertEquals("2.0×", z.label()); assertTrue(z.zoomed)
    }
}
