// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * Viewer: counts the time since anyone touched the Remote screen. After [limitMs] of no touches,
 * live view and listening pause, so a phone left on with the screen open doesn't keep the
 * camera streaming (and heating up) all night. Any touch starts the count again.
 * Times come from SystemClock.elapsedRealtime() (passed in, so tests can use plain numbers).
 */
class WatchIdle(private val limitMs: Long = 30 * 60_000L) {
    private var lastTouch: Long? = null

    fun touched(now: Long) { lastTouch = now }

    /** True once [limitMs] has passed since the last touch. The first question starts the count. */
    fun idle(now: Long): Boolean {
        val last = lastTouch ?: run { lastTouch = now; return false }
        return now - last >= limitMs
    }
}

const val WATCH_PAUSED_TEXT =
    "Live view paused after 30 minutes with no taps, to rest the camera. Tap anywhere to keep watching."
