// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo

const val SERVICE_TYPE = "_camremote._tcp."

/** Remote side: finds the camera phone via mDNS (AOSP NsdManager, no extra libraries). */
class NsdDiscovery(ctx: Context, private val onFound: (host: String, port: Int) -> Unit) {
    private val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager

    private val listener = object : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) {}
        override fun onDiscoveryStopped(serviceType: String) {}
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
            if (!serviceInfo.serviceType.startsWith("_camremote")) return
            nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val h = serviceInfo.host?.hostAddress ?: return
                    onFound(h, serviceInfo.port)
                }
            })
        }
    }

    fun start() {
        try { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) } catch (_: Exception) {}
    }

    fun stop() {
        try { nsd.stopServiceDiscovery(listener) } catch (_: Exception) {}
    }
}
