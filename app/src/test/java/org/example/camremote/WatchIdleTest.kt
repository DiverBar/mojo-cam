// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchIdleTest {
    private val min = 60_000L

    @Test fun firstQuestion_notIdle_andStartsCount() {
        val w = WatchIdle()
        assertFalse(w.idle(1_000))
        assertFalse(w.idle(1_000 + 30 * min - 1))
        assertTrue(w.idle(1_000 + 30 * min))
    }

    @Test fun touchRestartsCount() {
        val w = WatchIdle()
        w.touched(0)
        w.touched(20 * min)
        assertFalse(w.idle(49 * min))
        assertTrue(w.idle(50 * min))
    }

    @Test fun touchAfterIdle_playsAgain() {
        val w = WatchIdle()
        w.touched(0)
        assertTrue(w.idle(31 * min))
        w.touched(31 * min)
        assertFalse(w.idle(31 * min + 1))
    }

    @Test fun customLimit() {
        val w = WatchIdle(limitMs = 5_000)
        w.touched(0)
        assertFalse(w.idle(4_999))
        assertTrue(w.idle(5_000))
    }
}
