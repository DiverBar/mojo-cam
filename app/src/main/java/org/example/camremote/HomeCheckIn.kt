// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.net.Network
import android.net.VpnService
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pure rules for the "check in with the home computer" step: when to ask, and how to change ONLY the Endpoint host
 * of a saved away code. Never put a code in a message or a log: it holds this phone's private key.
 */

/** Strict dotted-decimal octets (digits only, no leading zeros, 0-255), or null. */
private fun strictOctets(s: String): List<Int>? {
    val parts = s.split('.')
    if (parts.size != 4) return null
    return parts.map { p ->
        if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' } || (p.length > 1 && p[0] == '0')) return null
        p.toInt().takeIf { it <= 255 } ?: return null
    }
}

/** The trimmed [s] when it is a public dotted IPv4 address (not private, loopback, link-local, CGNAT, reserved...), else null. */
fun publicIpv4OrNull(s: String): String? {
    val t = s.trim()
    val o = strictOctets(t) ?: return null
    val a = o[0]; val b = o[1]; val c = o[2]
    val bad = a == 0 || a == 10 || a == 127 || a >= 224 ||
        (a == 100 && b in 64..127) || (a == 169 && b == 254) || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
        (a == 192 && b == 0 && (c == 0 || c == 2)) || (a == 198 && (b == 18 || b == 19)) ||
        (a == 198 && b == 51 && c == 100) || (a == 203 && b == 0 && c == 113)
    return if (bad) null else t
}

private class Line(val section: String, val raw: String) {
    val clean = raw.substringBefore('#').trim()
    val key = if ('=' in clean) clean.substringBefore('=').trim().lowercase() else ""
    val value = if ('=' in clean) clean.substringAfter('=').trim() else ""
}

private fun lines(text: String): List<Line> {
    var sec = ""
    return text.lines().map { raw ->
        val c = raw.substringBefore('#').trim()
        if (c.startsWith("[") && c.endsWith("]")) sec = c.drop(1).dropLast(1).trim().lowercase()
        Line(sec, raw)
    }
}

private fun portOf(s: String): Int? =
    s.takeIf { it.length in 1..5 && it.all { c -> c in '0'..'9' } }?.toInt()?.takeIf { it in 1..65535 }

/** "a.b.c.d:port" (leading zeros allowed) as plain "a.b.c.d:port", or null. */
private fun normalised(hostPort: String): String? {
    val o = hostPortOctets(hostPort.substringBeforeLast(':', "")) ?: return null
    val p = portOf(hostPort.substringAfterLast(':', "")) ?: return null
    return o.joinToString(".") + ":" + p
}

private fun hostPortOctets(host: String): List<Int>? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    return parts.map { p ->
        if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
        p.toInt().takeIf { it <= 255 } ?: return null
    }
}

/** The code with only the [Peer] Endpoint host replaced (port kept); null unless [host] is public and the result still passes [checkAwayCode]. */
fun withEndpointHost(code: String, host: String, cameraHost: String): String? {
    val pub = publicIpv4OrNull(host) ?: return null
    val ls = lines(code)
    val at = ls.indices.filter { ls[it].section == "peer" && ls[it].key == "endpoint" }.singleOrNull() ?: return null
    val port = portOf(ls[at].value.substringAfterLast(':', "")) ?: return null
    val indent = ls[at].raw.takeWhile { it == ' ' || it == '\t' }
    val out = ls.mapIndexed { i, l -> if (i == at) "${indent}Endpoint = $pub:$port" else l.raw }.joinToString("\n")
    return if (checkAwayCode(out, cameraHost) is AwayCodeResult.Ok) out else null
}

/**
 * A separate desk-only config: this phone's key and address, the same peer, AllowedIPs = the desk address /32,
 * Endpoint = the home address ([viaHome]) or the saved one. No [MojoCam], no keepalive, no DNS. Null without a [MojoCam] section.
 * The result must still go through lockToApp before use.
 */
fun deskCode(code: String, viaHome: Boolean): String? {
    val hd = homeDeskOf(code) ?: return null
    val ls = lines(code)
    fun one(sec: String, key: String) = ls.filter { it.section == sec && it.key == key }.firstOrNull()?.value?.takeIf { it.isNotEmpty() }
    val priv = one("interface", "privatekey") ?: return null
    val addr = one("interface", "address") ?: return null
    val pub = one("peer", "publickey") ?: return null
    val desk = normalised(hd.desk) ?: return null
    val endpoint = if (viaHome) normalised(hd.home) else normalised(one("peer", "endpoint") ?: return null)
        ?.takeIf { publicIpv4OrNull(it.substringBeforeLast(':')) != null }   // away: the saved Endpoint must be a public IPv4
    if (endpoint == null) return null
    return "[Interface]\nPrivateKey = $priv\nAddress = $addr\n\n[Peer]\nPublicKey = $pub\nAllowedIPs = ${desk.substringBeforeLast(':')}/32\nEndpoint = $endpoint\n"
}

const val CHECK_IN_EVERY_MS = 3_600_000L

/**
 * Back home with the Remote screen open: pause live view and listening for a due check-in (they restart on their own
 * right after) — never while the person is talking.
 */
fun pauseMediaForCheckIn(talking: Boolean, due: Boolean): Boolean = due && !talking

/** Ask right after scanning ([force]) or when an hour has passed; a [lastMs] in the future counts as due. */
fun checkInDue(lastMs: Long, nowMs: Long, force: Boolean): Boolean =
    force || lastMs > nowMs || nowMs - lastMs >= CHECK_IN_EVERY_MS

/**
 * Only on the camera's own network, with a code that has a home-computer section, permission given, no VPN on, tunnel
 * not up, and not while live view, talk or listen runs ([busy]: a VPN starting for this app can cut its connections).
 */
fun checkInAllowed(
    wifi: List<LocalNet>, cameraHost: String, code: String?,
    permissionGiven: Boolean, anyVpnOn: Boolean, tunnelUp: Boolean, busy: Boolean,
): Boolean = !busy && permissionGiven && !anyVpnOn && !tunnelUp && code != null && homeDeskOf(code) != null && onCameraNetwork(wifi, cameraHost)

private const val DESK_CONNECT_MS = 8_000
private const val DESK_READ_MS = 10_000
private const val ADDRESS_MAX_BYTES = 64

/** Opened on the desk tunnel's own [net], so it always leaves inside the tunnel with the tunnel address. */
private fun deskConnection(net: Network, url: String, method: String): HttpURLConnection =
    (net.openConnection(URL(url)) as HttpURLConnection).apply {
        connectTimeout = DESK_CONNECT_MS
        readTimeout = DESK_READ_MS
        instanceFollowRedirects = false
        useCaches = false
        requestMethod = method
    }

/** At most [max] bytes of a 200 answer as text, or null. The answer is never logged. */
private fun smallAnswer(c: HttpURLConnection, max: Int): String? {
    if (c.responseCode != 200) return null
    val buf = ByteArray(max)
    var n = 0
    c.inputStream.use { s ->
        while (n < max) { val r = s.read(buf, n, max - n); if (r < 0) break; n += r }
    }
    return String(buf, 0, n, Charsets.US_ASCII)
}

/**
 * At home, now and then: a short desk-only tunnel to the home computer asks for the home's public address and, when
 * it changed, updates only the Endpoint host of the saved away code (S9). Silent on every problem; never prompts for
 * the VPN permission; never logs the code or the answer.
 */
object HomeCheckIn {
    private val running = AtomicBoolean(false)

    /** Set by the app while live view, talk or listen runs (and cleared when they stop): no check-in then. */
    @Volatile var mediaBusy = false

    /** True while a check-in runs: live view and listening wait for it (its short VPN would cut them). */
    val isRunning: Boolean get() = running.get()

    /**
     * From the main thread: does the work on its own background thread. [isRunning] is true from the moment this
     * returns (until the check ends), so the caller can hold live view back without a gap.
     */
    fun maybe(c: Context, force: Boolean = false, afterOwnTunnelDown: Boolean = false) {
        val app = c.applicationContext
        if (!running.compareAndSet(false, true)) return   // one at a time
        try {
            Thread {
                try {
                    // our away tunnel was just taken down: Android drops its network a moment later, and until then
                    // the check sees "a VPN is on" and skips; wait (up to 3 s) for it to go
                    if (afterOwnTunnelDown) waitForNoVpn(app)
                    check(app, force)
                } catch (e: Exception) { /* silent */ } finally { running.set(false) }
            }.start()
        } catch (e: Throwable) { running.set(false) }   // no thread: never leave live view waiting for good
    }

    private fun waitForNoVpn(c: Context, timeoutMs: Long = 3_000L) {
        val until = android.os.SystemClock.elapsedRealtime() + timeoutMs
        while (vpnOn(c) && android.os.SystemClock.elapsedRealtime() < until) Thread.sleep(50)
    }

    /** Has this phone's code a home-computer section and is a check-in due (at most hourly)? Cheap; main thread OK. */
    fun dueNow(c: Context): Boolean {
        val code = Settings.awayCode(c) ?: return false
        return homeDeskOf(code) != null && checkInDue(Settings.lastCheckInMs(c), System.currentTimeMillis(), force = false)
    }

    /** Blocking (background threads only, e.g. the battery check job). */
    fun runNow(c: Context, force: Boolean = false) {
        if (!running.compareAndSet(false, true)) return   // one at a time
        try { check(c.applicationContext, force) } catch (e: Exception) { /* silent */ } finally { running.set(false) }
    }

    private fun check(c: Context, force: Boolean) {
        val pair = Settings.pairing(c) ?: return
        val code = Settings.awayCode(c) ?: return
        val tunnel = AwayTunnel.get(c)
        val allowed = checkInAllowed(
            wifiNets(c), pair.host, code, VpnService.prepare(c) == null,
            vpnOn(c) && !tunnel.deskUp, tunnel.isUp, mediaBusy,
        )
        if (!allowed) return   // nothing tried: the time stays as it was
        val now = System.currentTimeMillis()
        if (!checkInDue(Settings.lastCheckInMs(c), now, force)) return
        Settings.setLastCheckInMs(c, now)   // recorded whatever the result
        val answer = tunnel.withDesk(code, viaHome = true) { base, net ->
            val conn = deskConnection(net, "$base/address", "GET")
            try { smallAnswer(conn, ADDRESS_MAX_BYTES) } finally { conn.disconnect() }
        } ?: return
        val updated = withEndpointHost(code, answer, pair.host) ?: return
        if (updated != code && Settings.awayCode(c) == code) Settings.saveAwayCode(c, updated)   // not if it was forgotten or replaced meanwhile
    }
}

/**
 * "Forget me": asks the home computer to remove this phone (S10), through a desk-only tunnel — via the home Wi-Fi
 * address when on the camera's network, else via the saved Endpoint. Blocking: background threads only; take the
 * main tunnel down first. True only on 202. Never prompts for the VPN permission.
 */
fun forgetMe(c: Context): Boolean = try {
    val code = Settings.awayCode(c)
    val pair = Settings.pairing(c)
    if (code == null || homeDeskOf(code) == null || VpnService.prepare(c) != null) false
    else AwayTunnel.get(c).withDesk(code, viaHome = pair != null && onCameraNetwork(wifiNets(c), pair.host)) { base, net ->
        val conn = deskConnection(net, "$base/forget", "POST")
        try {
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(0)
            conn.outputStream.close()
            conn.responseCode == 202
        } finally { conn.disconnect() }
    } == true
} catch (e: Exception) { false }
