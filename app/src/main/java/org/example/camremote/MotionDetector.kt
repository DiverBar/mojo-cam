// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import kotlin.math.abs

/** A coarse greyscale sample of one camera frame, in the sensor's orientation; values 0..255, row by row. */
class LumaGrid(val cols: Int, val rows: Int, val values: IntArray)

/**
 * Upright picture point (as the viewer sees it, 0..1) → the same point in the sensor's frame.
 * [rotation] is how far the frame must be turned clockwise to look upright (0, 90, 180 or 270).
 */
fun toSensor(u: Float, v: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
    90 -> v to 1f - u
    180 -> 1f - u to 1f - v
    270 -> 1f - v to u
    else -> u to v
}

/** The inverse of [toSensor]. */
private fun fromSensor(x: Float, y: Float, rotation: Int): Pair<Float, Float> = when (rotation) {
    90 -> 1f - y to x
    180 -> 1f - x to 1f - y
    270 -> y to 1f - x
    else -> x to y
}

/** [mean] brightness and the changed fractions (whole picture, inside the areas) are reported for tuning. */
data class MotionResult(
    val motion: Boolean, val tooDark: Boolean, val lightChange: Boolean,
    val mean: Double = 0.0, val changedFraction: Double = 0.0, val areaFraction: Double = 0.0
)

/**
 * Notices movement by comparing each grid with a slowly updated background.
 *
 * A cell has "changed" when it differs from the background by more than the sensitivity's threshold.
 * Motion = enough changed cells inside the marked areas (all cells if none) on two checks in a row.
 * A change across most of the picture is a light being switched, not motion; a very dark picture
 * can't be judged at all, and after a dark spell the picture keeps adjusting until it stops changing (at most about 10 s).
 */
class MotionDetector {

    private var background: FloatArray? = null
    private var candidateBefore = false
    private var warmupLeft = 0   // checks still allowed to skip after a dark spell (the picture is settling, not moving)
    private var stableChecks = 0 // settling checks in a row where the picture hardly changed
    private var maskKey: Triple<List<MotionArea>, Int, Pair<Int, Int>>? = null
    private var mask: BooleanArray = BooleanArray(0)

    @Synchronized
    fun reset() {
        background = null
        candidateBefore = false
        warmupLeft = 0
    }

    @Synchronized
    fun check(g: LumaGrid, rotation: Int, areas: List<MotionArea>, sensitivity: Sensitivity): MotionResult {
        val n = g.cols * g.rows
        val bg = background
        if (bg == null || bg.size != n) {
            background = FloatArray(n) { g.values[it].toFloat() }
            candidateBefore = false
            return MotionResult(motion = false, tooDark = g.values.average() < DARK_MEAN, lightChange = false)
        }

        val threshold = when (sensitivity) { Sensitivity.LOW -> 40; Sensitivity.MEDIUM -> 25; Sensitivity.HIGH -> 15 }
        val needed = when (sensitivity) { Sensitivity.LOW -> 0.10; Sensitivity.MEDIUM -> 0.04; Sensitivity.HIGH -> 0.015 }
        val inArea = maskFor(areas, rotation, g.cols, g.rows)

        var changed = 0
        var changedInArea = 0
        var areaCells = 0
        var sum = 0L
        for (i in 0 until n) {
            val cur = g.values[i]
            sum += cur
            val hit = abs(cur - bg[i]) > threshold
            if (hit) changed++
            if (inArea[i]) {
                areaCells++
                if (hit) changedInArea++
            }
        }

        val mean = sum.toDouble() / n
        val changedFraction = changed.toDouble() / n
        val areaFraction = if (areaCells > 0) changedInArea.toDouble() / areaCells else 0.0
        if (mean < DARK_MEAN) {
            update(bg, g)
            candidateBefore = false
            warmupLeft = WARMUP_MAX_CHECKS
            stableChecks = 0
            return MotionResult(false, true, false, mean, changedFraction, areaFraction)
        }
        if (warmupLeft > 0) {   // just came out of the dark: follow the picture until it stops changing
            var diff = 0.0
            for (i in 0 until n) diff += abs(g.values[i] - bg[i])
            stableChecks = if (diff / n < SETTLED_DIFF) stableChecks + 1 else 0
            warmupLeft = if (stableChecks >= SETTLED_CHECKS) 0 else warmupLeft - 1
            for (i in 0 until n) bg[i] = g.values[i].toFloat()
            candidateBefore = false
            return MotionResult(false, false, false, mean, changedFraction, areaFraction)
        }
        if (changedFraction > LIGHT_CHANGE_FRACTION) {
            for (i in 0 until n) bg[i] = g.values[i].toFloat()   // the new lighting is the background now
            candidateBefore = false
            return MotionResult(false, false, true, mean, changedFraction, areaFraction)
        }

        update(bg, g)
        val candidate = areaCells > 0 && areaFraction >= needed
        val motion = candidate && candidateBefore
        candidateBefore = candidate
        return MotionResult(motion, false, false, mean, changedFraction, areaFraction)
    }

    private fun update(bg: FloatArray, g: LumaGrid) {
        for (i in bg.indices) bg[i] += (g.values[i] - bg[i]) * BACKGROUND_RATE
    }

    /** Which cells lie inside any area (all of them when there are no areas); cached until the inputs change. */
    private fun maskFor(areas: List<MotionArea>, rotation: Int, cols: Int, rows: Int): BooleanArray {
        val key = Triple(areas, rotation, cols to rows)
        if (key == maskKey) return mask
        mask = BooleanArray(cols * rows) { i ->
            if (areas.isEmpty()) return@BooleanArray true
            val (u, v) = fromSensor((i % cols + 0.5f) / cols, (i / cols + 0.5f) / rows, rotation)
            areas.any { u >= it.x && u < it.x + it.w && v >= it.y && v < it.y + it.h }
        }
        maskKey = key
        return mask
    }

    private companion object {
        const val DARK_MEAN = 25.0
        const val LIGHT_CHANGE_FRACTION = 0.60
        const val BACKGROUND_RATE = 0.05f
        const val WARMUP_MAX_CHECKS = 50   // settling never lasts more than about 10 s (5 checks a second)
        const val SETTLED_DIFF = 1.0       // average change per dot below this = the picture has stopped changing
        const val SETTLED_CHECKS = 3       // ... for this many checks in a row
    }
}
