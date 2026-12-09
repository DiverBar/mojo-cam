// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.example.camremote.CameraMode.OFF
import org.example.camremote.CameraMode.ON
import org.example.camremote.CameraMode.WATCHING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraModesTest {

    private var now = 0L
    private val c = CameraModeController(lingerMs = 5_000, clock = { now })

    @Test fun nothingNeeded_idleOff_isOff() { assertEquals(OFF, c.update(false, false, IdleSetting.OFF, true)) }
    @Test fun nothingNeeded_idleWatch_isWatching() { assertEquals(WATCHING, c.update(false, false, IdleSetting.WATCH, true)) }
    @Test fun liveWanted_isOn() { assertEquals(ON, c.update(true, false, IdleSetting.OFF, true)) }
    @Test fun recording_isOn() { assertEquals(ON, c.update(false, true, IdleSetting.WATCH, true)) }

    @Test fun linger_keepsOnAfterNeedDrops() {
        c.update(true, false, IdleSetting.OFF, true); now = 4_999
        assertEquals(ON, c.update(false, false, IdleSetting.OFF, true))
        now = 5_000
        assertEquals(OFF, c.update(false, false, IdleSetting.OFF, true))
    }

    // A viewer reconnecting after a Wi-Fi blip must not close and reopen the camera.
    @Test fun needReturnsWithinLinger_noDrop() {
        c.update(true, false, IdleSetting.OFF, true); now = 3_000
        c.update(false, false, IdleSetting.OFF, true); now = 4_000
        assertEquals(ON, c.update(true, false, IdleSetting.OFF, true)); now = 8_000
        assertEquals(ON, c.update(false, false, IdleSetting.OFF, true))   // linger counts from 4 000
    }

    @Test fun onDropsToWatching_notOff_whenIdleWatch() {
        c.update(true, false, IdleSetting.WATCH, true); now = 5_000
        assertEquals(WATCHING, c.update(false, false, IdleSetting.WATCH, true))
    }

    @Test fun watchingDropsToOff_afterLinger_whenIdleTurnedOff() {
        c.update(false, false, IdleSetting.WATCH, true)
        assertEquals(WATCHING, c.update(false, false, IdleSetting.OFF, true)); now = 5_000
        assertEquals(OFF, c.update(false, false, IdleSetting.OFF, true))
    }

    @Test fun noPermission_isOffImmediately() {
        c.update(true, false, IdleSetting.WATCH, true)
        assertEquals(OFF, c.update(true, false, IdleSetting.WATCH, false))
    }

    @Test fun idleParse() {
        assertEquals(IdleSetting.WATCH, IdleSetting.parse("watch"))
        assertEquals(IdleSetting.OFF, IdleSetting.parse(null))
        assertEquals(IdleSetting.OFF, IdleSetting.parse("x"))
    }

    @Test fun slowestFixed_s6() {
        assertEquals(15 to 15, slowestFixedRange(listOf(15 to 15, 24 to 24, 10 to 30, 15 to 30, 30 to 30)))
    }

    @Test fun slowestFixed_noneBelow30() { assertNull(slowestFixedRange(listOf(10 to 30, 30 to 30))) }
}
