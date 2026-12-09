// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** How the viewer should reach the camera right now (design goal 4). */
enum class AwayRoute { DIRECT, TUNNEL, NOT_SET_UP, OTHER_VPN }

/** True when one of this phone's Wi-Fi addresses ([wifi]) is on the same network as the camera. */
fun onCameraNetwork(wifi: List<LocalNet>, cameraHost: String): Boolean {
    val cam = ipv4(cameraHost.substringBeforeLast(':')) ?: return false
    return wifi.any { n ->
        val ip = ipv4(n.ip) ?: return@any false
        if (n.prefix !in 1..32) return@any false
        val mask = -1 shl (32 - n.prefix)
        ip and mask == cam and mask
    }
}

/**
 * Direct is always tried first. Only when it failed ([directFailed]) does the tunnel come in: never for this
 * phone's own camera, never while another VPN app holds Android's one VPN slot, and only with a saved code.
 * A Wi-Fi that looks like home (a café also using 192.168.1.x) still gets the tunnel after direct failed;
 * without a code it keeps the old "camera not answering" route (DIRECT).
 */
fun awayRoute(wifi: List<LocalNet>, cameraHost: String, codeSaved: Boolean, otherVpn: Boolean, directFailed: Boolean): AwayRoute {
    val cam = ipv4(cameraHost.substringBeforeLast(':'))
    if (cam == null || cam ushr 24 == 127) return AwayRoute.DIRECT   // own camera (or no plain address): no tunnel
    if (!directFailed) return AwayRoute.DIRECT
    val looksLikeHome = onCameraNetwork(wifi, cameraHost)
    return when {
        otherVpn -> AwayRoute.OTHER_VPN
        codeSaved -> AwayRoute.TUNNEL
        looksLikeHome -> AwayRoute.DIRECT
        else -> AwayRoute.NOT_SET_UP
    }
}

/** Android shows our own tunnel as a VPN too; only a VPN that isn't ours counts as "another VPN". */
fun otherVpnOn(anyVpn: Boolean, ourTunnelUp: Boolean): Boolean = anyVpn && !ourTunnelUp

/** The tunnel goes down after [limitMs] with no camera use (design goal 4: 2 minutes). */
class AwayIdle(private val limitMs: Long = 120_000) {
    private var lastUse = Long.MIN_VALUE / 2
    fun used(nowMs: Long) { lastUse = nowMs }
    fun idle(nowMs: Long): Boolean = nowMs - lastUse >= limitMs
}

/**
 * Makes "take the tunnel down" stick even when a start is still under way (the start finishes after the down
 * request): a start takes a [ticket] before it begins and keeps the tunnel only if [stillWanted] afterwards.
 * [hold] (Forget is asking the home computer) also refuses every start until [release].
 */
class DownRequests {
    private val gen = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var held = false
    fun ticket(): Int = gen.get()
    fun down() { gen.incrementAndGet() }
    fun hold() { held = true; down() }
    fun release() { held = false }
    fun stillWanted(ticket: Int): Boolean = !held && gen.get() == ticket
}
