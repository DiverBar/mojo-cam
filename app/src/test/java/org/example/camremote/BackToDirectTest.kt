// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackToDirectTest {
    private val cam = "192.168.0.20:8765"

    @Test fun listensOnlyOnLookalikeTunnel() {
        val b = BackToDirect()
        assertTrue(b.shouldListen(tunnelUp = true, onLookalike = true, nowMs = 0))
        assertFalse(b.shouldListen(tunnelUp = false, onLookalike = true, nowMs = 0))
        assertFalse(b.shouldListen(tunnelUp = true, onLookalike = false, nowMs = 0))
    }

    @Test fun exactCameraAddressDropsTunnel() {
        assertTrue(BackToDirect().heard(cam, cam, tunnelUp = true, onLookalike = true, nowMs = 1000))
    }

    @Test fun otherAddressIgnored() {
        val b = BackToDirect()
        assertFalse(b.heard("192.168.0.30:8765", cam, true, true, 0))   // another camera / the camera moved
        assertFalse(b.heard("192.168.0.20:9999", cam, true, true, 0))   // same phone, other port
    }

    @Test fun tunnelDownIgnored() {
        val b = BackToDirect()
        assertFalse(b.heard(cam, cam, tunnelUp = false, onLookalike = true, nowMs = 0))
        assertFalse(b.heard(cam, cam, tunnelUp = true, onLookalike = false, nowMs = 0))
    }

    @Test fun failSoonAfterSwitchCoolsDown() {   // a fake announcement on a café Wi-Fi that looks like home
        val b = BackToDirect()
        assertTrue(b.heard(cam, cam, true, true, 1000))
        b.directFailed(startedAtMs = 14_000, nowMs = 15_000)
        assertFalse(b.shouldListen(true, true, 16_000))
        assertFalse(b.heard(cam, cam, true, true, 16_000))
        assertFalse(b.shouldListen(true, true, 314_999))
        assertTrue(b.shouldListen(true, true, 315_000))   // cool-down = 15 000 + 300 000
    }

    @Test fun lateFailureNoCoolDown() {   // the camera restarted again much later: listen as usual
        val b = BackToDirect()
        assertTrue(b.heard(cam, cam, true, true, 1000))
        b.directFailed(startedAtMs = 29_000, nowMs = 30_000)
        assertTrue(b.shouldListen(true, true, 30_001))
    }

    @Test fun requestStartedBeforeSwitchDoesNotCoolDown() {   // a slow status call still waiting on the tunnel
        val b = BackToDirect()
        assertTrue(b.heard(cam, cam, true, true, 10_000))
        b.directFailed(startedAtMs = 5_000, nowMs = 12_000)      // started before the switch: says nothing about direct
        assertTrue(b.shouldListen(true, true, 12_001))
        b.directFailed(startedAtMs = 10_500, nowMs = 14_000)     // started after the switch: the direct way failed
        assertFalse(b.shouldListen(true, true, 14_001))
    }

    @Test fun failureWithoutSwitchNoCoolDown() {
        val b = BackToDirect()
        b.directFailed(startedAtMs = 0, nowMs = 0)
        assertTrue(b.shouldListen(true, true, 1))
    }
}
