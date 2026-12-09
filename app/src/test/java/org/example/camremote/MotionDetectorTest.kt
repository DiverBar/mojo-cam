// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MotionDetectorTest {

    private val d = MotionDetector()

    private fun grid(fill: Int = 120, cols: Int = 80, rows: Int = 60) = LumaGrid(cols, rows, IntArray(cols * rows) { fill })

    /** A copy of [g] with the cells c0..c1-1, r0..r1-1 set to [value]. */
    private fun withBlock(g: LumaGrid, c0: Int, r0: Int, c1: Int, r1: Int, value: Int = 220): LumaGrid {
        val v = g.values.copyOf()
        for (r in r0 until r1) for (c in c0 until c1) v[r * g.cols + c] = value
        return LumaGrid(g.cols, g.rows, v)
    }

    private fun check(g: LumaGrid, areas: List<MotionArea> = emptyList(), s: Sensitivity = Sensitivity.MEDIUM, rotation: Int = 0) =
        d.check(g, rotation, areas, s)

    private fun close(expected: Pair<Float, Float>, actual: Pair<Float, Float>) {
        assertEquals(expected.first, actual.first, 1e-5f)
        assertEquals(expected.second, actual.second, 1e-5f)
    }

    @Test fun mapping_rotation0() { close(0.1f to 0.2f, toSensor(0.1f, 0.2f, 0)) }
    @Test fun mapping_rotation90() { close(0.2f to 0.9f, toSensor(0.1f, 0.2f, 90)) }
    @Test fun mapping_rotation180() { close(0.9f to 0.8f, toSensor(0.1f, 0.2f, 180)) }
    @Test fun mapping_rotation270() { close(0.8f to 0.1f, toSensor(0.1f, 0.2f, 270)) }

    @Test fun stillScene_noMotion() {
        repeat(10) { assertFalse(check(grid()).motion) }
    }

    // Grain in a dim-ish picture must not look like movement.
    @Test fun noiseOnly_noMotion() {
        val rnd = Random(1)
        repeat(20) {
            val g = LumaGrid(80, 60, IntArray(4800) { 120 + rnd.nextInt(-10, 11) })
            assertFalse(check(g).motion)
        }
    }

    @Test fun blockMoves_motionOnSecondCheck() {
        check(grid())
        val moved = withBlock(grid(), 30, 20, 50, 40)
        assertFalse(check(moved).motion)
        assertTrue(check(moved).motion)
    }

    // The numbers behind each decision, for tuning on a real phone.
    @Test fun reportsMeanAndFractions() {
        check(grid())
        val r = check(withBlock(grid(), 0, 0, 40, 60))   // left half changed
        assertEquals(170.0, r.mean, 0.5)
        assertEquals(0.5, r.changedFraction, 0.01)
        assertEquals(0.5, r.areaFraction, 0.01)
    }

    @Test fun singleFrameBlip_noMotion() {
        check(grid())
        assertFalse(check(withBlock(grid(), 30, 20, 50, 40)).motion)
        assertFalse(check(grid()).motion)
    }

    @Test fun moveOutsideAreas_noMotion() {
        val area = listOf(MotionArea(0f, 0f, 0.3f, 0.3f))
        check(grid(), area)
        val moved = withBlock(grid(), 60, 40, 80, 60)   // bottom-right, far from the top-left area
        repeat(3) { assertFalse(check(moved, area).motion) }
    }

    // On the S6 frames arrive turned 90°: the upright top-left is the sensor's bottom-left.
    @Test fun areaRespectsRotation() {
        val area = listOf(MotionArea(0f, 0f, 0.3f, 0.3f))
        check(grid(), area, rotation = 90)
        val moved = withBlock(grid(), 2, 45, 20, 58)
        assertFalse(check(moved, area, rotation = 90).motion)
        assertTrue(check(moved, area, rotation = 90).motion)
    }

    @Test fun wholePictureBrightens_isLightChange() {
        check(grid())
        val r = check(grid(200))
        assertTrue(r.lightChange)
        assertFalse(r.motion)
        assertFalse(check(grid(200)).motion)   // the new brightness is the background now
    }

    @Test fun darkScene_tooDark() {
        val r = check(grid(10))
        assertTrue(r.tooDark)
        assertFalse(r.motion)
    }

    // A camera that has just opened starts dark and brightens as exposure settles: not motion.
    @Test fun brighteningAfterDark_noMotion() {
        check(grid(5)); check(grid(10))          // too dark
        // Like a real room: the lit half brightens a lot, the shadowy half hardly at all.
        fun scene(lit: Int) = LumaGrid(80, 60, IntArray(4800) { i -> if (i % 80 < 40) lit else 40 })
        listOf(60, 110, 160, 190, 200, 200, 200, 200, 200, 200, 200, 200).forEach {
            assertFalse("lit at $it", check(scene(it)).motion)
        }
    }

    // A light switched back on: the camera keeps adjusting for several seconds, longer than a fixed wait.
    @Test fun slowSettlingAfterLightOn_noMotion() {
        check(grid(5)); check(grid(6))           // light off: too dark
        fun scene(lit: Int) = LumaGrid(80, 60, IntArray(4800) { i -> if (i % 80 < 40) lit else 40 })
        (listOf(60, 100, 130, 150, 160, 170, 180, 190, 200, 210, 220, 230, 240, 250) + List(10) { 250 }).forEach {
            assertFalse("lit at $it", check(scene(it)).motion)
        }
    }

    @Test fun movementAfterSettling_stillDetected() {
        check(grid(5))
        repeat(30) { check(grid()) }             // light on and settled
        val moved = withBlock(grid(), 30, 20, 50, 40)
        check(moved)
        assertTrue(check(moved).motion)
    }

    @Test fun sensitivityOrdering() {
        val small = withBlock(grid(), 35, 25, 44, 34)   // 9 x 9 cells, about 1.7 % of the picture
        val high = MotionDetector()
        high.check(grid(), 0, emptyList(), Sensitivity.HIGH); high.check(small, 0, emptyList(), Sensitivity.HIGH)
        assertTrue(high.check(small, 0, emptyList(), Sensitivity.HIGH).motion)
        val low = MotionDetector()
        low.check(grid(), 0, emptyList(), Sensitivity.LOW); low.check(small, 0, emptyList(), Sensitivity.LOW)
        assertFalse(low.check(small, 0, emptyList(), Sensitivity.LOW).motion)
    }
}
