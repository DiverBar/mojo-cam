// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MotionSettingsTest {

    @Test fun parse_empty() {
        assertEquals(emptyList<MotionArea>(), parseAreas(""))
        assertEquals(emptyList<MotionArea>(), parseAreas(null))
    }

    @Test fun parse_two() {
        assertEquals(
            listOf(MotionArea(0.1f, 0.2f, 0.3f, 0.4f), MotionArea(0.5f, 0.5f, 0.5f, 0.5f)),
            parseAreas("0.1,0.2,0.3,0.4;0.5,0.5,0.5,0.5")
        )
    }

    @Test fun parse_rejectsFive() { assertNull(parseAreas(List(5) { "0,0,0.1,0.1" }.joinToString(";"))) }

    @Test fun parse_rejectsOutOfRange() {
        assertNull(parseAreas("-0.1,0,0.5,0.5"))
        assertNull(parseAreas("0.8,0,0.5,0.5"))   // runs off the right edge
    }

    @Test fun parse_rejectsTiny() { assertNull(parseAreas("0,0,0.04,0.5")) }

    @Test fun parse_rejectsGarbage() {
        assertNull(parseAreas("a,b,c,d"))
        assertNull(parseAreas("0.1,0.2,0.3"))
    }

    @Test fun format_roundTrip() {
        val a = listOf(MotionArea(0.125f, 0.25f, 0.5f, 0.5f))
        assertEquals(a, parseAreas(formatAreas(a)))
    }

    @Test fun sensitivity_parse() {
        assertEquals(Sensitivity.HIGH, Sensitivity.parse("high"))
        assertNull(Sensitivity.parse("x"))
    }
}
