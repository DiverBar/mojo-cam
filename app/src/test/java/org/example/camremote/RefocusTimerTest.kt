// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefocusTimerTest {
    @Test fun firstCheckRefocuses() { assertTrue(RefocusTimer().due(0)) }

    @Test fun everyTwoSeconds() {
        val t = RefocusTimer()
        assertTrue(t.due(1_000))
        assertFalse(t.due(2_999))
        assertTrue(t.due(3_000))
    }

    @Test fun tapPausesCentreRefocusForThreeSeconds() {
        val t = RefocusTimer()
        assertTrue(t.due(0))
        t.tapped(1_500)
        assertFalse(t.due(2_000))
        assertFalse(t.due(4_499))
        assertTrue(t.due(4_500))
    }
}
