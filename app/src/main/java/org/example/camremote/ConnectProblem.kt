// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.IOException
import javax.net.ssl.SSLException

/**
 * Why the viewer couldn't talk to its camera, in terms a person can act on. UNREACHABLE = no answer
 * (the camera's network matches this phone's, or it can't be told); NO_WIFI / OTHER_WIFI / VPN_NO_ANSWER
 * come from [unreachableReason].
 */
enum class ConnectProblem {
    WRONG_KEY, NOT_MY_CAMERA, OLD_CAMERA, LOCKED, UNREACHABLE, NO_WIFI, OTHER_WIFI, VPN_NO_ANSWER,
    AWAY_NOT_SET_UP, HOME_NO_ANSWER, VPN_REFUSED, OTHER_VPN,  // built-in away access (0.9)
    CAMERA_NO_ANSWER_AWAY                                     // home answers, the camera doesn't (0.9.2)
}

/** From a reply code (or null) and/or an exception (or null); null = no connection problem. */
fun problemOf(code: Int?, error: Throwable?): ConnectProblem? {
    if (error != null) {
        val chain = generateSequence(error) { it.cause }.toList()
        return when {
            chain.any { it is FingerprintMismatch } -> ConnectProblem.NOT_MY_CAMERA
            chain.any { it is SSLException } -> ConnectProblem.OLD_CAMERA   // e.g. a v0.5 camera answering in plain HTTP
            chain.any { it is IOException } -> ConnectProblem.UNREACHABLE
            else -> ConnectProblem.UNREACHABLE
        }
    }
    return when (code) {
        403 -> ConnectProblem.WRONG_KEY
        429 -> ConnectProblem.LOCKED
        else -> null
    }
}

/** On a guest's phone a refused key means the owner removed it or its time ran out: say so, not "scan again". */
fun guestProblemText(p: ConnectProblem): String =
    if (p == ConnectProblem.WRONG_KEY) "Your guest access has ended. Ask the owner for a new invite." else problemText(p)

fun problemText(p: ConnectProblem): String = when (p) {
    ConnectProblem.WRONG_KEY -> "This camera no longer knows this phone. Scan its code again."
    ConnectProblem.NOT_MY_CAMERA -> "This doesn't look like your camera. Scan its code again."
    ConnectProblem.OLD_CAMERA -> "This camera needs updating."
    ConnectProblem.LOCKED -> "Too many tries. Wait a minute, then try again."
    ConnectProblem.UNREACHABLE -> "Can't reach the camera. Check that it is on and its camera is started."
    ConnectProblem.NO_WIFI -> "This phone isn't on Wi-Fi. At home, connect to the camera's Wi-Fi. Away from home, turn on your VPN."
    ConnectProblem.OTHER_WIFI -> "This phone is on a different Wi-Fi than the camera. Switch to the camera's Wi-Fi."
    ConnectProblem.VPN_NO_ANSWER -> "Can't reach the camera through your VPN. Check the home computer is on and awake."
    ConnectProblem.AWAY_NOT_SET_UP -> "You're away from the camera's Wi-Fi. To watch from anywhere, set up away access (ask your helper to set it up with the home computer)."
    ConnectProblem.HOME_NO_ANSWER -> "Can't reach home. Check the home computer is on and awake."
    ConnectProblem.VPN_REFUSED -> "Away access needs Android's permission. Tap Set up away access to ask again."
    ConnectProblem.OTHER_VPN -> "Another VPN is on. Turn it off to watch from away."
    ConnectProblem.CAMERA_NO_ANSWER_AWAY -> "Home answers, but the camera doesn't. Check the camera phone is on, plugged in and its camera is started."
}

/** One address of this phone on a network, with its prefix length (e.g. 192.168.0.42 / 24). */
data class LocalNet(val ip: String, val prefix: Int)

/**
 * When the camera doesn't answer: is this phone off Wi-Fi ([wifi] holds this phone's Wi-Fi addresses),
 * on another network than the camera, away from home with a VPN ([vpn]) that doesn't get through, or on
 * the camera's own network (the camera itself isn't answering)? On the camera's network the VPN is never
 * blamed. A camera address that isn't a plain IPv4 address, or this phone's own camera, gives UNREACHABLE.
 */
fun unreachableReason(wifi: List<LocalNet>, cameraHost: String, vpn: Boolean = false): ConnectProblem {
    val cam = ipv4(cameraHost.substringBeforeLast(':')) ?: return ConnectProblem.UNREACHABLE
    if (cam ushr 24 == 127) return ConnectProblem.UNREACHABLE   // 127.x: this phone is its own camera
    val mine = wifi.mapNotNull { n -> ipv4(n.ip)?.takeIf { n.prefix in 1..32 }?.let { it to n.prefix } }
    val same = mine.any { (ip, prefix) -> val mask = -1 shl (32 - prefix); ip and mask == cam and mask }
    return when {
        same -> ConnectProblem.UNREACHABLE
        vpn -> ConnectProblem.VPN_NO_ANSWER
        mine.isEmpty() -> ConnectProblem.NO_WIFI
        else -> ConnectProblem.OTHER_WIFI
    }
}

/** "a.b.c.d" as an Int, or null when it isn't exactly that. */
internal fun ipv4(s: String): Int? {   // also used by AwayCode.kt
    val parts = s.split('.')
    if (parts.size != 4) return null
    var v = 0
    for (p in parts) {
        val n = p.toIntOrNull()?.takeIf { p.length in 1..3 && it in 0..255 } ?: return null
        v = (v shl 8) or n
    }
    return v
}
