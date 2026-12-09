// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class ConnectProblemTest {
    @Test fun forbiddenIsWrongKey() { assertEquals(ConnectProblem.WRONG_KEY, problemOf(403, null)) }
    @Test fun tooManyIsLocked() { assertEquals(ConnectProblem.LOCKED, problemOf(429, null)) }
    @Test fun okIsNoProblem() { assertNull(problemOf(200, null)) }
    @Test fun otherCodeIsNoConnectProblem() { assertNull(problemOf(404, null)) }

    @Test fun fingerprintMismatchIsNotMyCamera() {
        val e = SSLHandshakeException("handshake").apply { initCause(FingerprintMismatch()) }
        assertEquals(ConnectProblem.NOT_MY_CAMERA, problemOf(null, e))
    }

    @Test fun otherTlsErrorIsOldCamera() {
        assertEquals(ConnectProblem.OLD_CAMERA, problemOf(null, SSLException("Unrecognized SSL message, plaintext connection?")))
    }

    @Test fun otherIoErrorIsUnreachable() {
        assertEquals(ConnectProblem.UNREACHABLE, problemOf(null, ConnectException("refused")))
        assertEquals(ConnectProblem.UNREACHABLE, problemOf(null, IOException("reset")))
    }

    @Test fun exactWords() {
        assertEquals("This camera no longer knows this phone. Scan its code again.", problemText(ConnectProblem.WRONG_KEY))
        assertEquals("This doesn't look like your camera. Scan its code again.", problemText(ConnectProblem.NOT_MY_CAMERA))
        assertEquals("This camera needs updating.", problemText(ConnectProblem.OLD_CAMERA))
        assertEquals("Too many tries. Wait a minute, then try again.", problemText(ConnectProblem.LOCKED))
        assertEquals("Can't reach the camera. Check that it is on and its camera is started.", problemText(ConnectProblem.UNREACHABLE))
        assertEquals("This phone isn't on Wi-Fi. At home, connect to the camera's Wi-Fi. Away from home, turn on your VPN.",
            problemText(ConnectProblem.NO_WIFI))
        assertEquals("This phone is on a different Wi-Fi than the camera. Switch to the camera's Wi-Fi.", problemText(ConnectProblem.OTHER_WIFI))
        assertEquals("Can't reach the camera through your VPN. Check the home computer is on and awake.",
            problemText(ConnectProblem.VPN_NO_ANSWER))
    }

    // ---- why the camera can't be reached: this phone's Wi-Fi networks vs the camera's address ----

    @Test fun noWifiAddresses() { assertEquals(ConnectProblem.NO_WIFI, unreachableReason(emptyList(), "192.168.0.20:8765")) }

    @Test fun sameNetwork() {
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(listOf(LocalNet("192.168.0.42", 24)), "192.168.0.20:8765"))
    }

    @Test fun otherNetwork() {
        assertEquals(ConnectProblem.OTHER_WIFI, unreachableReason(listOf(LocalNet("192.168.3.100", 24)), "192.168.0.20:8765"))
    }

    @Test fun widerPrefixCounts() {
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(listOf(LocalNet("10.0.7.5", 16)), "10.0.1.9:8765"))
    }

    @Test fun ipv6AndOthersIgnored() {
        assertEquals(ConnectProblem.UNREACHABLE,
            unreachableReason(listOf(LocalNet("fe80::1", 64), LocalNet("192.168.0.42", 24)), "192.168.0.20:8765"))
        assertEquals(ConnectProblem.NO_WIFI, unreachableReason(listOf(LocalNet("fe80::1", 64)), "192.168.0.20:8765"))
    }

    @Test fun ownPhoneLoopbackIsNeutral() {
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(emptyList(), "127.0.0.1:8765"))
    }

    @Test fun hostnameIsNeutral() {
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(listOf(LocalNet("192.168.3.1", 24)), "camera.local:8765"))
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(listOf(LocalNet("192.168.3.1", 24)), "300.1.2.3:8765"))
    }

    // ---- away from home: a VPN (the WireGuard tunnel to the laptop at home) is on ----

    @Test fun mobileDataNoVpnIsNoWifi() {
        assertEquals(ConnectProblem.NO_WIFI, unreachableReason(emptyList(), "192.168.0.20:8765", vpn = false))
    }

    @Test fun mobileDataWithVpnIsVpnNoAnswer() {
        assertEquals(ConnectProblem.VPN_NO_ANSWER, unreachableReason(emptyList(), "192.168.0.20:8765", vpn = true))
    }

    @Test fun otherWifiWithVpnIsVpnNoAnswer() {
        assertEquals(ConnectProblem.VPN_NO_ANSWER, unreachableReason(listOf(LocalNet("10.0.0.5", 24)), "192.168.0.20:8765", vpn = true))
    }

    @Test fun homeWifiWithVpnIsStillUnreachable() {   // on the camera's own network the tunnel isn't the problem
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(listOf(LocalNet("192.168.0.42", 24)), "192.168.0.20:8765", vpn = true))
    }

    @Test fun ownCameraIgnoresVpn() {
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(emptyList(), LOOPBACK_HOST, vpn = true))
    }

    @Test fun hostnameIgnoresVpn() {
        assertEquals(ConnectProblem.UNREACHABLE, unreachableReason(emptyList(), "camera.local:8765", vpn = true))
    }


    @Test fun guestWrongKeyText() {
        assertEquals("Your guest access has ended. Ask the owner for a new invite.", guestProblemText(ConnectProblem.WRONG_KEY))
        assertEquals(problemText(ConnectProblem.LOCKED), guestProblemText(ConnectProblem.LOCKED))
    }
}
