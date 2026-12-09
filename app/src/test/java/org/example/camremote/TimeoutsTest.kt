// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeoutsTest {
    @Test fun homeIsQuick() { assertEquals(Timeouts(2_500, 4_000), linkTimeouts(away = false)) }
    @Test fun awayIsPatient() { assertEquals(Timeouts(8_000, 10_000), linkTimeouts(away = true)) }
    // A guest joins once; an old phone on slow Wi-Fi needed more than 4 s (Galaxy S3, 2026-11-30)
    @Test fun joiningIsPatient() { assertEquals(Timeouts(10_000, 15_000), JOIN_TIMEOUTS) }

    private val pair = PairInfo("192.168.0.20:8765", "k", "ab")

    @Test fun linkIsHomeByDefault() {
        val link = CameraLink(pair)
        assertFalse(link.away)
        assertEquals(linkTimeouts(false), link.timeouts)
    }

    @Test fun linkFollowsAwayCheckEachTime() {   // the phone can leave the Wi-Fi while the screen is open
        var away = false
        val link = CameraLink(pair) { away }
        assertEquals(linkTimeouts(false), link.timeouts)
        away = true
        assertTrue(link.away)
        assertEquals(linkTimeouts(true), link.timeouts)
    }

    @Test fun awayDoesNotChangeTag() {   // the tag tells pairings apart; being away isn't a new pairing
        assertEquals(CameraLink(pair).tag, CameraLink(pair) { true }.tag)
    }
}
