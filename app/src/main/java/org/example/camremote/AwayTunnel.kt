// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.net.Network
import android.os.SystemClock
import com.wireguard.android.backend.BackendException
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config

/**
 * The viewer's private connection home (design goals 3–4, S2): WireGuard's own engine (GoBackend) on
 * Android's VpnService. The code is always locked to CamRemote ([lockToApp]) and was checked to reach only
 * the camera ([checkAwayCode]) before it was saved. One per app ([get]); [up] blocks, so call it off the
 * main thread. Errors never contain the code (it holds this phone's private key).
 */
class AwayTunnel private constructor(private val app: Context) {
    private val backend by lazy { GoBackend(app) }
    private val idle = AwayIdle()
    private val tunnel = object : Tunnel {
        override fun getName() = "camremote"
        override fun onStateChange(newState: Tunnel.State) { isUp = newState == Tunnel.State.UP }
    }
    /** The short desk-only tunnel ([withDesk]): its own object, so it never touches [isUp]. */
    private val deskTunnel = object : Tunnel {
        override fun getName() = "mojodesk"
        override fun onStateChange(newState: Tunnel.State) {}
    }

    @Volatile var isUp = false
        private set

    /** True only while [withDesk] has its short tunnel up (it is ours, so it isn't "another VPN"). */
    @Volatile var deskUp = false
        private set

    /** "Down" requests that must win over a start still under way, and Forget's [hold]. */
    private val downs = DownRequests()

    /** Blocks (call off the main thread). A [down] or [hold] that arrives while this is starting wins: it ends down. */
    fun up(code: String): Result<Unit> = upLocked(code, downs.ticket())   // the ticket is taken before waiting for the lock

    /**
     * A ticket for a start decided on earlier (e.g. before a direct attempt that may take seconds): pass it to
     * [up] so a [down] in between (the screen left) cancels that start.
     */
    fun ticket(): Int = downs.ticket()

    /** Like [up], with a [ticket] taken earlier: any [down] or [hold] since then wins. */
    fun up(code: String, ticket: Int): Result<Unit> = upLocked(code, ticket)

    @Synchronized private fun upLocked(code: String, ticket: Int): Result<Unit> {
        if (isUp) { used(); return Result.success(Unit) }
        if (!downs.stillWanted(ticket)) return Result.failure(IllegalStateException("away tunnel not started: closed meanwhile"))
        // a code forgotten (or replaced) since the caller read it is never started
        if (Settings.awayCode(app) != code) return Result.failure(IllegalStateException("away tunnel not started: code changed"))
        return try {
            val config = Config.parse(lockToApp(withoutMojoSection(code), app.packageName).byteInputStream())
            backend.setState(tunnel, Tunnel.State.UP, config)
            isUp = true   // before the check below: a down() either sees this or has changed the ticket
            if (!downs.stillWanted(ticket)) {
                try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (e: Exception) { /* already down */ }
                isUp = false
                return Result.failure(IllegalStateException("away tunnel not started: closed meanwhile"))
            }
            used()
            Result.success(Unit)
        } catch (e: BackendException) {
            Result.failure(IllegalStateException("away tunnel didn't start: ${e.reason}"))
        } catch (e: Exception) {
            Result.failure(IllegalStateException("away tunnel didn't start: ${e.javaClass.simpleName}"))
        }
    }

    /**
     * Not locked when already down, so the main thread never waits behind a running [withDesk]; a start still under
     * way sees the request and takes its tunnel down itself ([DownRequests]).
     */
    fun down() { downs.down(); if (isUp) downLocked() }

    /** Forget: down now, and no start (screen, battery check) until [release]. [withDesk] still works. */
    fun hold() { downs.hold(); if (isUp) downLocked() }
    fun release() = downs.release()

    @Synchronized private fun downLocked() {
        if (!isUp) return
        try { backend.setState(tunnel, Tunnel.State.DOWN, null) } catch (e: Exception) { /* already down */ }
        isUp = false
    }

    /**
     * Epoch ms of the laptop's last WireGuard handshake on this tunnel, 0 if none (or the tunnel is down).
     * Only a time is read; nothing about the code or keys leaves here.
     */
    fun latestHandshakeMs(): Long = if (isUp) handshakeLocked() else 0L

    @Synchronized private fun handshakeLocked(): Long {
        if (!isUp) return 0
        return try {
            val stats = backend.getStatistics(tunnel)
            stats.peers().maxOfOrNull { key -> stats.peer(key)?.latestHandshakeEpochMillis() ?: 0L } ?: 0L
        } catch (e: Exception) { 0L }
    }

    /**
     * Home only, off the main thread: brings up a separate tunnel that reaches only the home computer's desk
     * ([deskCode], always locked to this app), runs [block] with the desk's address and the tunnel's own network (wait up to 3 s for it), and always takes it down again.
     * Null (nothing done) when the main tunnel is up, the code has no usable home-computer section, or the tunnel
     * didn't start. Never prompts for the VPN permission (Android refuses without it) and never logs the code.
     */
    @Synchronized fun <T> withDesk(code: String, viaHome: Boolean, block: (deskBase: String, net: Network) -> T): T? {
        if (isUp) return null
        val hd = homeDeskOf(code) ?: return null
        if (ipv4(hd.desk.substringBeforeLast(':')) != DESK_IP || hd.desk.substringAfterLast(':').toIntOrNull() != DESK_PORT) return null
        val desk = deskCode(code, viaHome) ?: return null
        val tunnelIp = tunnelIpOf(desk) ?: return null
        return try {
            val config = Config.parse(lockToApp(desk, app.packageName).byteInputStream())
            deskUp = true
            backend.setState(deskTunnel, Tunnel.State.UP, config)
            // ask only through the tunnel's own network, once Android has it ready (else the knock can leave with
            // the Wi-Fi address and the home computer drops it)
            val net = waitForTunnelNetwork(app, tunnelIp) ?: return null
            block(DESK_BASE, net)
        } catch (e: Exception) {
            null   // silent: no permission, another VPN, no answer... (the exception may not be shown: never the code)
        } finally {
            try { backend.setState(deskTunnel, Tunnel.State.DOWN, null) } catch (e: Exception) { /* already down */ }
            deskUp = false
        }
    }

    /** Marks camera use, so the 2-minute idle limit starts again. */
    fun used() { if (isUp) idle.used(SystemClock.elapsedRealtime()) }

    fun downIfIdle(nowMs: Long) { if (isUp && idle.idle(nowMs)) down() }

    companion object {
        @Volatile private var one: AwayTunnel? = null
        fun get(c: Context): AwayTunnel =
            one ?: synchronized(this) { one ?: AwayTunnel(c.applicationContext).also { one = it } }

        /** For code without a Context (CameraLink): marks use only if the tunnel exists and is up. */
        fun markUsed() { one?.used() }
        fun isUpNow(): Boolean = one?.isUp == true
        fun isDeskUpNow(): Boolean = one?.deskUp == true

        /** The home computer's desk, reachable only inside the desk tunnel (and the only plain-http address allowed). */
        private const val DESK_IP = (10 shl 24) or (8 shl 16) or 1
        private const val DESK_PORT = 8766
        const val DESK_BASE = "http://10.8.0.1:8766"
    }
}

/** True when this phone reaches the camera the long way round: off Wi-Fi, through a VPN, or through our tunnel. */
fun reachesCameraAway(c: Context): Boolean =
    wifiNets(c).isEmpty() || (vpnOn(c) && !AwayTunnel.isDeskUpNow()) || AwayTunnel.isUpNow()   // the desk tunnel doesn't carry the camera
