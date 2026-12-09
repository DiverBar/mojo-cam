// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ScanGateTest {
    // Sharp moments are short with a shaky hand: try (nearly) every camera picture, at most 20 a second.
    @Test fun upToTwentyTriesASecond() {
        val g = ScanGate()
        assertTrue(g.tryNow(1000))
        assertFalse(g.tryNow(1030))   // 30 ms later: too soon
        assertTrue(g.tryNow(1050))    // 50 ms later: ok
        assertFalse(g.tryNow(1099))
        assertTrue(g.tryNow(1100))
    }

    @Test fun sameTextReportedOnce() {
        val g = ScanGate()
        assertEquals("a", g.found("a"))
        assertNull(g.found("a"))
        assertEquals("b", g.found("b"))
        assertEquals("a", g.found("a"))   // a different code in between: report again
    }

    @Test fun nothingFoundReportsNothing() {
        val g = ScanGate()
        assertNull(g.found(null))
        assertEquals("a", g.found("a"))
        assertNull(g.found(null))
        assertNull(g.found("a"))          // losing sight of the code for a moment doesn't repeat it
    }
}
