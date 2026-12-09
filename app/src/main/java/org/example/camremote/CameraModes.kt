// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.os.SystemClock

/** What the camera is doing. Declaration order is the rank: OFF < WATCHING < ON. */
enum class CameraMode { OFF, WATCHING, ON }

/** What the camera does when nobody is watching live and nothing is recording. */
enum class IdleSetting {
    OFF, WATCH;

    companion object {
        /** Reads the saved text; only "watch" means WATCH, anything else (or nothing) is OFF. */
        fun parse(s: String?): IdleSetting = if (s == "watch") WATCH else OFF
    }
}

/**
 * Decides the camera mode from what is needed right now.
 *
 * Going up (e.g. a viewer arrives) is immediate. Going down waits [lingerMs] after the need was
 * last there, so a viewer who reconnects after a Wi-Fi blip doesn't make the camera close and
 * reopen. No camera permission means OFF straight away.
 */
class CameraModeController(
    private val lingerMs: Long = 5_000,
    private val clock: () -> Long = SystemClock::elapsedRealtime
) {
    private var current = CameraMode.OFF
    private var lastNeedAt = 0L

    @Synchronized
    fun update(liveWanted: Boolean, recording: Boolean, idle: IdleSetting, cameraAllowed: Boolean): CameraMode {
        val now = clock()
        if (!cameraAllowed) {
            current = CameraMode.OFF
            return current
        }
        val target = when {
            liveWanted || recording -> CameraMode.ON
            idle == IdleSetting.WATCH -> CameraMode.WATCHING
            else -> CameraMode.OFF
        }
        if (target >= current) {
            current = target
            lastNeedAt = now
        } else if (now - lastNeedAt >= lingerMs) {
            current = target
            lastNeedAt = now
        }
        return current
    }
}

/** The slowest fixed frame-rate range below 30 fps (e.g. 15..15 on the S6), or null if there is none. */
fun slowestFixedRange(ranges: List<Pair<Int, Int>>): Pair<Int, Int>? =
    ranges.filter { it.first == it.second && it.second < 30 }.minByOrNull { it.second }
