// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities

/** This phone's addresses on Wi-Fi networks (empty when not on Wi-Fi, or if Android won't say). */
@Suppress("DEPRECATION")   // allNetworks: the API 24-friendly way to see every network
fun wifiNets(c: Context): List<LocalNet> = try {
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        .flatMap { n -> cm.getLinkProperties(n)?.linkAddresses.orEmpty() }
        .mapNotNull { a -> a.address.hostAddress?.let { LocalNet(it.substringBefore('%'), a.prefixLength) } }
} catch (e: Exception) {
    emptyList()
}

/** True when Android reports a VPN network (e.g. the WireGuard tunnel home); false if it won't say. */
@Suppress("DEPRECATION")   // allNetworks: see wifiNets
fun vpnOn(c: Context): Boolean = try {
    val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true }
} catch (e: Exception) {
    false
}
