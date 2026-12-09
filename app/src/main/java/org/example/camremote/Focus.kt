// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * How sharp the middle of a picture is: the average brightness step between neighbouring pixels in
 * the centre half of the luma (Y) plane, sampled every 2nd pixel. A sharp picture has big steps at
 * edges; a blurry one has small ones. Only useful compared with itself over time (same scene).
 */
fun sharpness(y: ByteBuffer, width: Int, height: Int, rowStride: Int, pixelStride: Int = 1): Double {
    if (width < 8 || height < 8) return 0.0
    fun at(x: Int, r: Int) = y.get(r * rowStride + x * pixelStride).toInt() and 0xff
    var sum = 0L
    var n = 0
    var r = height / 4
    while (r < height * 3 / 4) {
        var x = width / 4
        while (x < width * 3 / 4) {
            val p = at(x, r)
            sum += abs(at(x + 1, r) - p) + abs(at(x, r + 1) - p)
            n += 2
            x += 2
        }
        r += 2
    }
    return if (n == 0) 0.0 else sum.toDouble() / n
}

/**
 * Decides when the camera should focus. The phone's own continuous focus wanders when the camera sits
 * still in a dim room (clear at first, blurry later), so CamRemote focuses once, holds it, and only
 * focuses again when:
 *  - the camera has just opened (after [settleMs], so exposure has settled first),
 *  - the picture has stayed clearly softer than right after the last focus ([softFraction] for
 *    [softForMs]), at most every [minGapMs] — not when it's too dark to judge ([minBaseline]),
 *  - [periodicMs] has passed since the last focus (the scene may have changed),
 *  - a viewer asked for it ([manualRequest]; at most every [manualGapMs]).
 * Feed it a sharpness sample a few times a second; it answers true when it's time to focus.
 */
class FocusKeeper(
    private val settleMs: Long = 1_500,
    private val measureMs: Long = 2_000,
    private val softFraction: Double = 0.6,
    private val softForMs: Long = 3_000,
    private val minGapMs: Long = 15_000,
    private val periodicMs: Long = 5 * 60_000,
    private val manualGapMs: Long = 2_000,
    private val minBaseline: Double = 1.5
) {
    private var openedAt = 0L
    private var lastFocusAt = 0L          // 0 = not focused since the camera opened
    private var baseline: Double? = null  // how sharp it was just after the last focus
    private var measured = 0.0
    private var measuredCount = 0
    private var smooth: Double? = null
    private var softSince: Long? = null
    private var manual = false

    @Synchronized fun cameraOpened(now: Long) {
        openedAt = now; lastFocusAt = 0L; resetMeasure(); manual = false
    }

    @Synchronized fun manualRequest() { manual = true }

    /** How many times it has said "focus" — shown in the camera's status, for tuning. */
    @get:Synchronized var focusCount = 0
        private set

    @Synchronized fun sample(now: Long, sharp: Double): Boolean {
        val s = smooth?.let { it * 0.7 + sharp * 0.3 } ?: sharp
        smooth = s
        val since = now - lastFocusAt
        val due = when {
            lastFocusAt == 0L -> now - openedAt >= settleMs
            manual -> since >= manualGapMs
            since >= periodicMs -> true
            else -> false
        }
        if (due) return focusNow(now)
        // The lens moves for about a second after a focus; then learn how sharp "in focus" is.
        if (since < 1_000) return false
        val base = baseline
        if (base == null) {
            measured += s; measuredCount++
            if (since >= 1_000 + measureMs && measuredCount > 0) baseline = measured / measuredCount
            return false
        }
        if (base < minBaseline || s >= base * softFraction) { softSince = null; return false }
        val start = softSince ?: now.also { softSince = it }
        return if (now - start >= softForMs && since >= minGapMs) focusNow(now) else false
    }

    private fun focusNow(now: Long): Boolean {
        lastFocusAt = now; manual = false; focusCount++; resetMeasure()
        return true
    }

    private fun resetMeasure() { baseline = null; measured = 0.0; measuredCount = 0; softSince = null; smooth = null }
}
