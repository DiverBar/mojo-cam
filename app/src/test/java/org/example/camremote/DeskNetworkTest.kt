// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskNetworkTest {
    private val desk = "[Interface]\nPrivateKey = cFJpdmF0ZUtleUZvclRlc3RpbmdPbmx5MDEyMzQ1Njc4OTA=\nAddress = 10.8.0.4/32\n\n" +
        "[Peer]\nPublicKey = TGFwdG9wUHVibGljS2V5Rm9yVGVzdGluZzAxMjM0NTY3OD0=\nAllowedIPs = 10.8.0.1/32\nEndpoint = 192.168.0.5:51820\n"

    @Test fun tunnelIpComesFromTheInterfaceAddress() {
        assertEquals("10.8.0.4", tunnelIpOf(desk))
    }

    @Test fun tunnelIpTakesTheFirstOfSeveralAddressesAndAnyCase() {
        assertEquals("10.8.0.4", tunnelIpOf(desk.replace("10.8.0.4/32", "10.8.0.4/32, fd00::4/128")))
        assertEquals("10.8.0.4", tunnelIpOf(desk.replace("[Interface]", "[interface]").replace("Address =", "address=")))
    }

    @Test fun tunnelIpNullWithoutAStrictAddress() {
        assertNull(tunnelIpOf(desk.replace("Address = 10.8.0.4/32\n", "")))
        assertNull(tunnelIpOf(desk.replace("10.8.0.4/32", "10.8.0.04/32")))
        assertNull(tunnelIpOf(desk.replace("10.8.0.4/32", "fd00::4/128")))
        assertNull(tunnelIpOf(desk.replace("Address", "Endpoint")))   // only [Interface] Address counts
    }

    @Test fun picksTheVpnNetworkCarryingTheTunnelAddress() {
        val nets = listOf(
            NetView(isVpn = false, addresses = listOf("192.168.0.50")),   // Wi-Fi
            NetView(isVpn = true, addresses = listOf("10.8.0.4")),
        )
        assertEquals(1, pickTunnelNetwork(nets, "10.8.0.4"))
    }

    @Test fun neverPicksWifiOrAnotherVpn() {
        assertNull(pickTunnelNetwork(listOf(NetView(false, listOf("10.8.0.4"))), "10.8.0.4"))   // not a VPN
        assertNull(pickTunnelNetwork(listOf(NetView(true, listOf("10.9.0.2"))), "10.8.0.4"))   // someone else's VPN
        assertNull(pickTunnelNetwork(emptyList(), "10.8.0.4"))                                   // not ready yet
    }
}
