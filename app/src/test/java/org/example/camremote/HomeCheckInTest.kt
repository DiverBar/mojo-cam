// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCheckInTest {
    private val cam = "192.168.0.20:8765"
    private val net = listOf(LocalNet("192.168.0.50", 24))

    private fun code(endpoint: String = "81.2.69.142:51820", mojoSection: String = "\n\n[MojoCam]\nHome = 192.168.50.5:51820\nDesk = 10.8.0.1:8766") = """
        [Interface]
        Address = 10.8.0.4/32
        PrivateKey = cFJpdmF0ZUtleUZvclRlc3RpbmdPbmx5MDEyMzQ1Njc4OTA=
        DNS = 1.1.1.1

        [Peer]
        PublicKey = TGFwdG9wUHVibGljS2V5Rm9yVGVzdGluZzAxMjM0NTY3OD0=
        Endpoint = $endpoint
        AllowedIPs = 192.168.0.20/32
        PersistentKeepalive = 25
    """.trimIndent() + mojoSection

    @Test fun backHomeLiveViewPausesOnlyForADueCheckInAndNeverWhileTalking() {
        assertTrue(pauseMediaForCheckIn(talking = false, due = true))
        assertFalse(pauseMediaForCheckIn(talking = true, due = true))    // never cut someone talking
        assertFalse(pauseMediaForCheckIn(talking = false, due = false))  // at most hourly: no needless gap
    }

    @Test fun publicIpv4() {
        assertEquals("81.2.69.142", publicIpv4OrNull(" 81.2.69.142\n"))
        for (s in listOf("10.0.0.1", "100.64.0.1", "192.168.0.1", "127.0.0.1", "2001:db8::1", "1.2.3", "<html>", "",
            "172.16.0.1", "169.254.1.1", "0.1.2.3", "224.0.0.1", "240.0.0.1", "255.255.255.255", "192.0.2.1", "198.51.100.1",
            "203.0.113.9", "198.18.0.1", "192.0.0.1", "081.2.69.142", "81.2.69.256", "81.2.69.+1", "81.2.69.1.5", "81. 2.69.1"))
            assertNull(s, publicIpv4OrNull(s))
    }

    @Test fun endpointOnlyChanges() {
        val out = withEndpointHost(code(), "81.2.69.200", cam)!!
        assertTrue(out.contains("Endpoint = 81.2.69.200:51820"))
        assertEquals(code().lines().map { if (it.startsWith("Endpoint") || it.trim().startsWith("Endpoint")) "X" else it },
            out.lines().map { if (it.trim().startsWith("Endpoint")) "X" else it })
    }

    @Test fun endpointKeepsPort() {
        assertTrue(withEndpointHost(code("81.2.69.142:51999"), "81.2.69.200", cam)!!.contains("Endpoint = 81.2.69.200:51999"))
    }

    @Test fun endpointPrivateRefused() {
        assertNull(withEndpointHost(code(), "192.168.0.5", cam))
        assertNull(withEndpointHost(code(), "081.2.69.200", cam))
        assertNull(withEndpointHost(code(), "81.2.69.200", "192.168.9.9:8765"))
    }

    @Test fun deskCodeHome() {
        val d = deskCode(code(), viaHome = true)!!
        assertTrue(d.contains("Endpoint = 192.168.50.5:51820"))
        assertTrue(d.contains("AllowedIPs = 10.8.0.1/32"))
        assertTrue(d.contains("PrivateKey = cFJpdmF0ZUtleUZvclRlc3RpbmdPbmx5MDEyMzQ1Njc4OTA="))
        assertTrue(d.contains("Address = 10.8.0.4/32"))
        assertTrue(d.contains("PublicKey = TGFwdG9wUHVibGljS2V5Rm9yVGVzdGluZzAxMjM0NTY3OD0="))
        for (bad in listOf("192.168.0.20", "MojoCam", "PersistentKeepalive", "DNS", "81.2.69.142", "Desk")) assertFalse(bad, d.contains(bad))
    }

    @Test fun deskCodeAway() {
        val d = deskCode(code(), viaHome = false)!!
        assertTrue(d.contains("Endpoint = 81.2.69.142:51820"))
        assertTrue(d.contains("AllowedIPs = 10.8.0.1/32"))
        assertFalse(d.contains("192.168"))
    }

    @Test fun deskCodeAwayLeadingZerosNormalised() {   // normalised to plain octets, then must be public
        assertTrue(deskCode(code("081.002.069.142:51820"), false)!!.contains("Endpoint = 81.2.69.142:51820"))
    }

    @Test fun deskCodeAwayNotPublicRefused() {
        for (e in listOf("192.168.0.5:51820", "010.0.0.1:51820", "home.example.org:51820", "81.2.69.142", "81.2.69.142:0"))
            assertNull(e, deskCode(code(e), false))
    }

    @Test fun deskCodeNoSection() { assertNull(deskCode(code(mojoSection = ""), true)); assertNull(deskCode(code(mojoSection = ""), false)) }

    @Test fun deskCodeNormalisesLeadingZeros() {
        val d = deskCode(code(mojoSection = "\n\n[MojoCam]\nHome = 192.168.050.005:51820\nDesk = 10.8.0.001:8766"), true)!!
        assertTrue("home endpoint normalised", d.contains("Endpoint = 192.168.50.5:51820"))
        assertTrue("desk address normalised", d.contains("AllowedIPs = 10.8.0.1/32"))
    }

    @Test fun due() {
        assertTrue(checkInDue(0, 3_600_000, false))
        assertFalse(checkInDue(0, 3_599_999, false))
        assertTrue(checkInDue(1_000, 1_001, true))
        assertTrue(checkInDue(5_000, 1_000, false))
    }

    @Test fun allowed() {
        val c = code()
        fun a(w: List<LocalNet> = net, code: String? = c, perm: Boolean = true, vpn: Boolean = false, up: Boolean = false, busy: Boolean = false) =
            checkInAllowed(w, cam, code, perm, vpn, up, busy)
        assertTrue(a())
        assertFalse(a(code = null))
        assertFalse(a(code = code(mojoSection = "")))
        assertFalse(a(perm = false))
        assertFalse(a(vpn = true))
        assertFalse(a(up = true))
        assertFalse(a(w = listOf(LocalNet("10.20.30.40", 24))))
        assertFalse(a(w = emptyList()))
    }

    @Test fun notWhileLiveViewTalkOrListenRuns() {
        assertFalse(checkInAllowed(net, cam, code(), true, false, false, busy = true))
        assertTrue(checkInAllowed(net, cam, code(), true, false, false, busy = false))
    }

    // --- S9 attack angles: only the ONE [Peer] Endpoint may ever change; a desk code carries nothing extra.

    @Test fun publicIpv4AcceptedBoundaries() {
        for (s in listOf("100.63.255.255", "100.128.0.1", "172.15.0.1", "172.32.0.1", "198.17.0.1", "198.20.0.1",
            "192.0.1.1", "223.255.255.255"))
            assertEquals(s, s, publicIpv4OrNull(s))
    }

    @Test fun endpointInInterfaceIsNeverTheOneChanged() {
        val c = code().replace("DNS = 1.1.1.1", "DNS = 1.1.1.1\nEndpoint = 9.9.9.9:51820")
        val out = withEndpointHost(c, "81.2.69.200", cam)
        if (out != null) {
            assertTrue(out.contains("Endpoint = 9.9.9.9:51820"))
            assertTrue(out.contains("Endpoint = 81.2.69.200:51820"))
            assertFalse(out.contains("81.2.69.142"))
        }
    }

    @Test fun endpointInMojoCamIsNeverTheOneChanged() {
        val c = code(mojoSection = "\n\n[MojoCam]\nHome = 192.168.50.5:51820\nDesk = 10.8.0.1:8766\nEndpoint = 9.9.9.9:51820")
        val out = withEndpointHost(c, "81.2.69.200", cam)
        if (out != null) {
            assertTrue(out.contains("Endpoint = 9.9.9.9:51820"))
            assertTrue(out.contains("Endpoint = 81.2.69.200:51820"))
        }
    }

    @Test fun twoEndpointsInPeerRefused() {
        val c = code().replace("Endpoint = 81.2.69.142:51820", "Endpoint = 81.2.69.142:51820\nEndpoint = 9.9.9.9:51820")
        assertNull(withEndpointHost(c, "81.2.69.200", cam))
    }

    @Test fun secondPeerRefused() {
        val c = code() + "\n\n[Peer]\nPublicKey = TGFwdG9wUHVibGljS2V5Rm9yVGVzdGluZzAxMjM0NTY3OD0=\nEndpoint = 9.9.9.9:51820\nAllowedIPs = 0.0.0.0/0"
        assertNull(withEndpointHost(c, "81.2.69.200", cam))
    }

    @Test fun endpointWithoutSpacesWorks() {
        val c = code().replace("Endpoint = 81.2.69.142:51820", "Endpoint=1.2.3.4:51820")
        assertTrue(withEndpointHost(c, "81.2.69.200", cam)!!.contains("Endpoint = 81.2.69.200:51820"))
        assertTrue(deskCode(c, false)!!.contains("Endpoint = 1.2.3.4:51820"))
    }

    @Test fun endpointWithTrailingCommentWorks() {
        val c = code("81.2.69.142:51999 # home")
        assertTrue(withEndpointHost(c, "81.2.69.200", cam)!!.contains("Endpoint = 81.2.69.200:51999"))
        assertTrue(deskCode(c, false)!!.contains("Endpoint = 81.2.69.142:51999"))
    }

    @Test fun deskCodeDropsCraftedExtras() {
        val c = code()
            .replace("DNS = 1.1.1.1", "DNS = 1.1.1.1\nIncludedApplications = com.example.other\nExcludedApplications = io.github.diverbar.mojocam")
            .replace("AllowedIPs = 192.168.0.20/32", "AllowedIPs = 192.168.0.20/32\nAllowedIPs = 0.0.0.0/0")
        for (viaHome in listOf(true, false)) {
            val d = deskCode(c, viaHome)!!
            for (bad in listOf("IncludedApplications", "ExcludedApplications", "DNS", "0.0.0.0/0", "192.168.0.20", "com.example.other"))
                assertFalse("$viaHome $bad", d.contains(bad))
            assertEquals(1, d.lines().count { it.startsWith("AllowedIPs") })
        }
    }
}
