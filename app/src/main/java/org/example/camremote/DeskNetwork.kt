// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.SystemClock

/**
 * The desk tunnel's own Android network. Asking the desk through it (Network.openConnection) means the knock always
 * leaves inside the tunnel with the tunnel address as sender. Without it, a knock made in the first moments after the
 * tunnel starts can leave with the Wi-Fi address, and the home computer rightly drops it (seen 2026-12-09).
 */

/** What [pickTunnelNetwork] needs to know about one Android network. */
data class NetView(val isVpn: Boolean, val addresses: List<String>)

private val STRICT_IPV4 = Regex("""(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)(\.(25[0-5]|2[0-4]\d|1\d\d|[1-9]?\d)){3}""")

/** The [Interface] Address of a desk code without its /prefix, or null unless it is a strict IPv4. */
fun tunnelIpOf(deskCode: String): String? {
    var section = ""
    for (raw in deskCode.lines()) {
        val line = raw.trim()
        if (line.startsWith("[")) { section = line.lowercase(); continue }
        if (section != "[interface]") continue
        val eq = line.indexOf('=')
        if (eq < 0 || line.substring(0, eq).trim().lowercase() != "address") continue
        val ip = line.substring(eq + 1).substringBefore(',').trim().substringBefore('/')
        return ip.takeIf { STRICT_IPV4.matches(it) }
    }
    return null
}

/** Index of the VPN network that carries [tunnelIp], or null (not ready yet, or only other networks). */
fun pickTunnelNetwork(nets: List<NetView>, tunnelIp: String): Int? =
    nets.indexOfFirst { it.isVpn && tunnelIp in it.addresses }.takeIf { it >= 0 }

private const val WAIT_STEP_MS = 50L

/**
 * Android shows a new VPN network a moment before it can carry traffic; until then binding a socket to it fails.
 * Binding an unconnected UDP socket sends nothing, so it is a safe readiness test.
 */
private fun usable(n: Network): Boolean = try {
    java.net.DatagramSocket().use { s -> n.bindSocket(s); true }
} catch (e: Exception) { false }

/** Waits (blocking, background threads only) up to [timeoutMs] for the tunnel's network to be ready; null if it isn't. */
@Suppress("DEPRECATION")   // allNetworks: the API 24-friendly way to see every network
fun waitForTunnelNetwork(c: Context, tunnelIp: String, timeoutMs: Long = 3_000L): Network? {
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val until = SystemClock.elapsedRealtime() + timeoutMs
    while (true) {
        val nets = try { cm.allNetworks.toList() } catch (e: Exception) { emptyList() }
        val views = nets.map { n ->
            try {
                NetView(
                    cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true,
                    cm.getLinkProperties(n)?.linkAddresses.orEmpty().mapNotNull { it.address.hostAddress },
                )
            } catch (e: Exception) { NetView(false, emptyList()) }
        }
        pickTunnelNetwork(views, tunnelIp)?.let { if (usable(nets[it])) return nets[it] }
        if (SystemClock.elapsedRealtime() >= until) return null
        try { Thread.sleep(WAIT_STEP_MS) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); return null }
    }
}
