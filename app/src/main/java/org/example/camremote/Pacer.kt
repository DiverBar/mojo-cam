// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** The screen ticker's step. */
const val TICK_MS = 500L

/**
 * How often an open Remote screen asks the camera for its status (0.9.6; was every second). Kept under the camera's
 * 2-second hang-up on a quiet connection (CameraService starts the server with a 2 s read timeout, for talk), so the
 * phone keeps one connection open and reuses it instead of a new encrypted connection each time.
 */
const val STATUS_EVERY_MS = 1_500L

/** Says when something that runs on the ticker is due again: at most once per [intervalMs]. */
class Pacer(private val intervalMs: Long) {
    private var last: Long? = null

    fun due(now: Long): Boolean {
        val l = last
        if (l != null && now - l < intervalMs) return false
        last = now
        return true
    }

    fun reset() { last = null }
}
