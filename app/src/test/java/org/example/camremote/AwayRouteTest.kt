// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwayRouteTest {
    private val cam = "192.168.0.20:8765"
    private val home = listOf(LocalNet("192.168.0.42", 24))
    private val cafe = listOf(LocalNet("10.0.0.7", 24))
    private val cafeLikeHome = listOf(LocalNet("192.168.0.50", 24))

    private fun route(wifi: List<LocalNet>, saved: Boolean = true, otherVpn: Boolean = false, failed: Boolean = false, host: String = cam) =
        awayRoute(wifi, host, codeSaved = saved, otherVpn = otherVpn, directFailed = failed)

    @Test fun onCameraWifi_direct() {
        assertEquals(AwayRoute.DIRECT, route(home))
        assertEquals(AwayRoute.DIRECT, route(home, saved = false))
    }

    @Test fun mobileData_tunnel() {
        assertEquals(AwayRoute.TUNNEL, route(emptyList(), failed = true))
        assertEquals(AwayRoute.NOT_SET_UP, route(emptyList(), saved = false, failed = true))
    }

    @Test fun otherWifi_tunnel() {
        assertEquals(AwayRoute.TUNNEL, route(cafe, failed = true))
        assertEquals(AwayRoute.NOT_SET_UP, route(cafe, saved = false, failed = true))
    }

    @Test fun sameSubnetButDirectFailed_triesTunnel() {
        assertEquals(AwayRoute.DIRECT, route(cafeLikeHome))                  // looks like home: try direct first
        assertEquals(AwayRoute.TUNNEL, route(cafeLikeHome, failed = true))   // direct failed: maybe a café, try home
        assertEquals(AwayRoute.DIRECT, route(cafeLikeHome, saved = false, failed = true))   // keep the camera message
    }

    @Test fun otherVpnBlocks() {
        assertEquals(AwayRoute.OTHER_VPN, route(emptyList(), otherVpn = true, failed = true))
        assertEquals(AwayRoute.OTHER_VPN, route(cafe, otherVpn = true, failed = true))
        assertEquals(AwayRoute.DIRECT, route(home, otherVpn = true))   // at home another VPN doesn't matter
    }

    @Test fun ownCamera_direct() {
        assertEquals(AwayRoute.DIRECT, route(emptyList(), failed = true, host = "127.0.0.1:8765"))
        assertEquals(AwayRoute.DIRECT, route(cafe, failed = true, host = "127.0.0.1:8765"))
    }

    @Test fun ourOwnTunnelIsNotAnotherVpn() {
        assertFalse(otherVpnOn(anyVpn = true, ourTunnelUp = true))
        assertTrue(otherVpnOn(anyVpn = true, ourTunnelUp = false))
        assertFalse(otherVpnOn(anyVpn = false, ourTunnelUp = false))
    }

    @Test fun idleAfterTwoMinutes() {
        val idle = AwayIdle()
        idle.used(0)
        assertFalse(idle.idle(119_999))
        assertTrue(idle.idle(120_000))
        idle.used(100_000)
        assertFalse(idle.idle(200_000))
        assertTrue(idle.idle(220_000))
    }

    @Test fun problemTexts() {
        assertEquals("You're away from the camera's Wi-Fi. To watch from anywhere, set up away access (ask your helper to set it up with the home computer).",
            problemText(ConnectProblem.AWAY_NOT_SET_UP))
        assertEquals("Can't reach home. Check the home computer is on and awake.", problemText(ConnectProblem.HOME_NO_ANSWER))
        assertEquals("Away access needs Android's permission. Tap Set up away access to ask again.", problemText(ConnectProblem.VPN_REFUSED))
        assertEquals("Another VPN is on. Turn it off to watch from away.", problemText(ConnectProblem.OTHER_VPN))
    }
}
