// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AreaEditorTest {

    private fun close(e: MotionArea, a: MotionArea?) {
        assertNotNull(a); a!!
        assertEquals(e.x, a.x, 0.001f); assertEquals(e.y, a.y, 0.001f)
        assertEquals(e.w, a.w, 0.001f); assertEquals(e.h, a.h, 0.001f)
    }

    @Test fun fitCenter_wideImageInTallView() {
        val b = fitCenter(1000f, 2000f, 640f, 480f)
        assertEquals(0f, b.left, 0.01f); assertEquals(625f, b.top, 0.01f)
        assertEquals(1000f, b.width, 0.01f); assertEquals(750f, b.height, 0.01f)
    }

    private val box = ImageBox(0f, 0f, 1000f, 500f)

    @Test fun dragInside_givesNormalisedArea() { close(MotionArea(0.1f, 0.1f, 0.5f, 0.5f), areaFromDrag(box, 100f, 50f, 600f, 300f)) }
    @Test fun dragBackwards_sameArea() { close(MotionArea(0.1f, 0.1f, 0.5f, 0.5f), areaFromDrag(box, 600f, 300f, 100f, 50f)) }

    // Drags often run into the bars around a fit-centred picture: the area stops at the picture's edge.
    @Test fun dragPastEdge_isClamped() {
        close(MotionArea(0f, 0f, 0.3f, 1f), areaFromDrag(ImageBox(0f, 100f, 1000f, 500f), -50f, 50f, 300f, 700f))
    }

    @Test fun tinyDrag_isNoArea() { assertNull(areaFromDrag(box, 100f, 100f, 120f, 120f)) }

    @Test fun tapInsideArea_hitsIt() {
        val areas = listOf(MotionArea(0.1f, 0.1f, 0.3f, 0.3f), MotionArea(0.2f, 0.2f, 0.3f, 0.3f))
        assertEquals(0, hitArea(box, areas, 120f, 60f))
        assertEquals(1, hitArea(box, areas, 250f, 125f))   // inside both: the later (drawn on top) wins
    }

    @Test fun tapOutside_isNull() { assertNull(hitArea(box, listOf(MotionArea(0.1f, 0.1f, 0.3f, 0.3f)), 900f, 450f)) }

    @Test fun fifthArea_refused() {
        assertTrue(canAdd(List(3) { MotionArea(0f, 0f, 0.1f, 0.1f) }))
        assertFalse(canAdd(List(4) { MotionArea(0f, 0f, 0.1f, 0.1f) }))
    }

    @Test fun toView_roundTrip() {
        val a = MotionArea(0.2f, 0.3f, 0.4f, 0.5f)
        val v = toView(box, a)
        close(a, areaFromDrag(box, v[0], v[1], v[2], v[3]))
    }
}
