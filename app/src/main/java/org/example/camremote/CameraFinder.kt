// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Decides whether an address found on the Wi-Fi is the paired camera at a new address. [probe] asks
 * that address for its status with the saved key and fingerprint (true = it answered as our camera).
 * Each address is tried once; after the camera is found nothing more is tried.
 */
class MoveCheck(private val savedHost: String, private val probe: (String) -> Boolean) {
    private val tried = HashSet<String>()
    private var done = false

    /** The new address if [found] is our camera, else null. */
    @Synchronized fun check(found: String): String? {
        if (done || found == savedHost) return null
        if (found.substringBeforeLast(':').contains(':')) return null   // IPv6: can't be saved as ip:port
        if (!tried.add(found)) return null
        if (!probe(found)) return null
        done = true
        return found
    }
}

/**
 * Looks for the paired camera on the Wi-Fi (its NSD announcement) when it no longer answers at the saved
 * address, e.g. after the router gave it a new one. Only a camera that answers with the saved
 * fingerprint and key counts, so another CamRemote camera is never taken by mistake. [onMoved] runs on
 * a background thread.
 */
class CameraFinder(ctx: Context, private val saved: PairInfo, private val onMoved: (PairInfo) -> Unit) {
    private val worker: ExecutorService = Executors.newSingleThreadExecutor()
    private val check = MoveCheck(saved.host) { host ->
        try {
            val c = CameraLink(saved.copy(host = host)).open("status")
            val ok = c.responseCode == 200
            c.disconnect()
            ok
        } catch (_: Exception) {
            false   // not our camera (wrong fingerprint), wrong key, or not reachable: ignore this one
        }
    }
    private val nsd = NsdDiscovery(ctx) { ip, port ->
        worker.runIfOpen { check.check("$ip:$port")?.let { onMoved(saved.copy(host = it)) } }
    }

    fun start() = nsd.start()

    fun stop() {
        nsd.stop()
        worker.shutdownNow()
    }
}

/** Runs [block] on this executor, or drops it when the executor was already shut down (e.g. a late
 *  NSD answer after the finder stopped) instead of throwing on Android's callback thread. */
internal fun ExecutorService.runIfOpen(block: () -> Unit) {
    try { execute(block) } catch (_: RejectedExecutionException) { }
}
