// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingRulesTest {

    /** Feeds [n] frames [spacingNs] apart and counts how many the thinner keeps. */
    private fun count(t: FrameThinner, spacingNs: Long, n: Int) = (0 until n).count { t.accept(it * spacingNs) }

    @Test fun thinner_halves30fpsTo15() { assertEquals(5, count(FrameThinner(15), 33_333_333, 10)) }

    @Test fun thinner_keepsAll15fps() { assertEquals(5, count(FrameThinner(15), 66_666_666, 5)) }

    @Test fun thinner_resetAcceptsNextFrame() {
        val t = FrameThinner(15)
        t.accept(0)
        t.reset()
        assertTrue(t.accept(1_000))
    }

    @Test fun policy_rollsOnDuration() {
        val p = SegmentPolicy(1_000_000, 100)
        assertFalse(p.shouldRollOver(999_999, 0))
        assertTrue(p.shouldRollOver(1_000_000, 0))
    }

    @Test fun policy_rollsOnSize() {
        val p = SegmentPolicy(1_000_000, 100)
        assertFalse(p.shouldRollOver(0, 99))
        assertTrue(p.shouldRollOver(0, 100))
    }
}
