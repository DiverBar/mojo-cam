// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PacerTest {
    @Test fun firstTimeIsDueThenWaitsTheInterval() {
        val p = Pacer(1_500)
        assertTrue(p.due(10_000))
        assertFalse(p.due(10_500)); assertFalse(p.due(11_499))
        assertTrue(p.due(11_500))
        assertFalse(p.due(12_000))
    }

    @Test fun halfSecondTicksGiveStatusEveryOneAndAHalfSeconds() {   // the Remote screen's ticker
        val status = Pacer(STATUS_EVERY_MS); val rest = Pacer(1_000)
        var t = 0L; val statusAt = mutableListOf<Long>(); val restAt = mutableListOf<Long>()
        repeat(13) { if (status.due(t)) statusAt += t; if (rest.due(t)) restAt += t; t += TICK_MS }
        assertEquals(listOf(0L, 1_500L, 3_000L, 4_500L, 6_000L), statusAt)
        assertEquals(listOf(0L, 1_000L, 2_000L, 3_000L, 4_000L, 5_000L, 6_000L), restAt)
    }

    @Test fun statusStaysUnderTheCamerasTwoSecondHangUp() {   // so one connection can be kept and reused
        assertTrue(STATUS_EVERY_MS < 2_000)
    }

    @Test fun resetMakesItDueAtOnce() {
        val p = Pacer(1_500); p.due(0); p.reset()
        assertTrue(p.due(100))
    }
}
