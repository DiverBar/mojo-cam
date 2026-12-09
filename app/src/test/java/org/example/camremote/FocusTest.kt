// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class FocusTest {
    private fun picture(w: Int, h: Int, f: (Int, Int) -> Int): ByteBuffer {
        val b = ByteArray(w * h)
        for (r in 0 until h) for (x in 0 until w) b[r * w + x] = f(x, r).toByte()
        return ByteBuffer.wrap(b)
    }

    @Test fun flatPictureHasNoSharpness() {
        assertEquals(0.0, sharpness(picture(64, 48) { _, _ -> 128 }, 64, 48, 64), 0.0)
    }

    @Test fun sharpEdgesBeatSoftOnes() {
        val sharp = sharpness(picture(64, 48) { x, r -> if ((x / 3 + r / 3) % 2 == 0) 30 else 220 }, 64, 48, 64)
        val soft = sharpness(picture(64, 48) { x, _ -> 30 + (x * 3) % 190 }, 64, 48, 64)   // gentle ramps
        assertTrue("sharp=$sharp soft=$soft", sharp > soft * 2)
    }

    @Test fun rowStrideAndTinyPicturesAreSafe() {
        val padded = picture(80, 48) { x, r -> if (x >= 64) 0 else if ((x / 3 + r / 3) % 2 == 0) 30 else 220 }
        assertTrue(sharpness(padded, 64, 48, 80) > 0.0)
        assertEquals(0.0, sharpness(ByteBuffer.wrap(ByteArray(16)), 4, 4, 4), 0.0)
    }

    // ---- when to focus ----

    /** Feeds [sharp] every 200 ms from [from] to [to]; returns the times it said "focus". */
    private fun FocusKeeper.run(from: Long, to: Long, sharp: (Long) -> Double): List<Long> {
        val out = mutableListOf<Long>()
        var t = from
        while (t <= to) { if (sample(t, sharp(t))) out += t; t += 200 }
        return out
    }

    @Test fun focusesOnceAfterOpeningThenHolds() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        val focuses = k.run(0, 60_000) { 10.0 }
        assertEquals(listOf(1_600L), focuses)   // first sample at or after 1.5 s
    }

    @Test fun refocusesWhenItStaysSoft() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        val focuses = k.run(0, 60_000) { t -> if (t < 20_000) 10.0 else 4.0 }   // goes blurry at 20 s
        assertEquals(2, focuses.size)
        assertTrue("refocus at ${focuses[1]}", focuses[1] in 23_000L..25_000L)   // ~3 s of soft, smoothing
    }

    @Test fun briefSoftnessDoesNotRefocus() {   // a dog walking past the lens
        val k = FocusKeeper().apply { cameraOpened(0) }
        val focuses = k.run(0, 60_000) { t -> if (t in 20_000L..21_500L) 3.0 else 10.0 }
        assertEquals(1, focuses.size)
    }

    @Test fun neverRefocusesForBlurMoreOftenThanTheGap() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        val focuses = k.run(0, 4_000) { 10.0 } + k.run(4_200, 12_000) { 2.0 }
        assertEquals(listOf(1_600L), focuses)   // soft from 4.2 s, but the last focus was under 15 s ago
    }

    @Test fun tooDarkToJudgeNeverRefocusesForBlur() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        val focuses = k.run(0, 120_000) { t -> if (t < 20_000) 1.0 else 0.2 }
        assertEquals(1, focuses.size)
    }

    @Test fun refocusesEveryFiveMinutes() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        val focuses = k.run(0, 11 * 60_000L) { 10.0 }
        assertEquals(3, focuses.size)   // open, +5 min, +10 min
    }

    @Test fun manualRequestFocusesAtOnce() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        k.run(0, 30_000) { 10.0 }
        k.manualRequest()
        assertTrue(k.sample(30_200, 10.0))
        assertFalse(k.sample(30_400, 10.0))
        assertEquals(2, k.focusCount)
    }

    @Test fun reopeningStartsOver() {
        val k = FocusKeeper().apply { cameraOpened(0) }
        k.run(0, 10_000) { 10.0 }
        k.cameraOpened(100_000)
        assertFalse(k.sample(100_200, 10.0))
        assertTrue(k.sample(101_600, 10.0))
    }
}
