// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BatteryWarningsTest {
    private val fresh = BatteryWarnState()

    @Test fun above20_nothing() = assertEquals(BatteryWarning.NONE to fresh, decideBatteryWarning(21, false, fresh))
    @Test fun at20_low() = assertEquals(BatteryWarning.LOW to BatteryWarnState(true, false), decideBatteryWarning(20, false, fresh))
    @Test fun low_once() = assertEquals(BatteryWarning.NONE, decideBatteryWarning(18, false, BatteryWarnState(true, false)).first)
    @Test fun at10_veryLow() =
        assertEquals(BatteryWarning.VERY_LOW to BatteryWarnState(true, true), decideBatteryWarning(10, false, BatteryWarnState(true, false)))

    // A check delayed by Doze can miss 20..11 entirely: only "very low", and no "low" afterwards.
    @Test fun jumpStraightTo8_onlyVeryLow() {
        val (w, s) = decideBatteryWarning(8, false, fresh)
        assertEquals(BatteryWarning.VERY_LOW to BatteryWarnState(true, true), w to s)
        assertEquals(BatteryWarning.NONE, decideBatteryWarning(7, false, s).first)
    }

    @Test fun charging_noWarning_andRearms() =
        assertEquals(BatteryWarning.NONE to fresh, decideBatteryWarning(15, true, BatteryWarnState(true, true)))

    @Test fun chargedThenUnpluggedLow_warnsAgain() {
        val (_, s) = decideBatteryWarning(15, true, BatteryWarnState(true, false))
        assertEquals(BatteryWarning.LOW, decideBatteryWarning(15, false, s).first)
    }

    // The S6's gauge wobbles 20 -> 21 -> 20: no second "low".
    @Test fun wobbleAround20_noRepeat() {
        val s21 = decideBatteryWarning(21, false, BatteryWarnState(true, false)).second
        assertEquals(BatteryWarning.NONE, decideBatteryWarning(20, false, s21).first)
    }

    @Test fun above25_rearms() = assertEquals(fresh, decideBatteryWarning(26, false, BatteryWarnState(true, true)).second)

    @Test fun unknownLevel_nothing() =
        assertEquals(BatteryWarning.NONE to BatteryWarnState(true, false), decideBatteryWarning(-1, false, BatteryWarnState(true, false)))

    @Test fun texts() {
        assertEquals("Camera battery is low: 20%. Plug it in soon.", batteryWarningText(BatteryWarning.LOW, 20))
        assertEquals("Camera battery is very low: 9%. It will turn off soon.", batteryWarningText(BatteryWarning.VERY_LOW, 9))
        assertEquals("", batteryWarningText(BatteryWarning.NONE, 50))
    }

    @Test fun statusLine() {
        assertEquals("Battery: 64%, not charging", batteryStatusLine(64, false))
        assertEquals("Battery: 100%, charging", batteryStatusLine(100, true))
        assertNull(batteryStatusLine(null, null))   // older camera
        assertNull(batteryStatusLine(-1, false))    // phone didn't know
    }
}
