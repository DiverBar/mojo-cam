// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * "The camera hasn't answered for 30 minutes" (0.9.3, viewer only). Found 2026-11-29: the S6's camera was stopped for
 * about 2½ hours and nothing told anyone. The 15-minute background check decides, for each run, what it learned.
 */
enum class CheckVerdict {
    ANSWERED,        // the camera replied (directly or through home)
    CAMERA_SILENT,   // we know the camera is the silent one: on its own Wi-Fi, or home answered but the camera didn't
    UNKNOWN          // can't tell (no away access, home didn't answer, Android blocked the connection): no conclusion
}

/**
 * [answered]: a reply came back. [onCameraWifi]: this phone is on the camera's network. [homeAnswered]: the laptop
 * answered the tunnel (see [homeAnsweredRecently]). Being away without a working connection home is never blamed
 * on the camera, so a dead laptop or a blocked tunnel doesn't raise a false "camera off".
 */
fun checkVerdict(answered: Boolean, onCameraWifi: Boolean, homeAnswered: Boolean): CheckVerdict = when {
    answered -> CheckVerdict.ANSWERED
    onCameraWifi || homeAnswered -> CheckVerdict.CAMERA_SILENT
    else -> CheckVerdict.UNKNOWN
}

/** [silentSinceMs]: wall-clock time of the first silent check in a row (0 = the camera answered last time we knew). */
data class SilenceState(val silentSinceMs: Long = 0, val warned: Boolean = false)

const val CAMERA_SILENT_AFTER_MS = 30 * 60 * 1000L

const val CAMERA_SILENT_TEXT =
    "The camera hasn't answered for 30 minutes. Check the camera phone is on, plugged in and its camera is started."

enum class SilenceAction { NONE, WARN, CLEAR }   // CLEAR: the camera is back, take the warning down

/**
 * One check's effect. Warns once per silence, after [CAMERA_SILENT_AFTER_MS] of silent checks in a row; UNKNOWN changes
 * nothing (neither starts nor ends a silence). A clock that jumped backwards restarts the count instead of warning.
 */
fun decideSilence(state: SilenceState, verdict: CheckVerdict, nowMs: Long): Pair<SilenceAction, SilenceState> = when (verdict) {
    CheckVerdict.UNKNOWN -> SilenceAction.NONE to state
    CheckVerdict.ANSWERED -> (if (state.warned) SilenceAction.CLEAR else SilenceAction.NONE) to SilenceState()
    CheckVerdict.CAMERA_SILENT -> {
        val since = if (state.silentSinceMs <= 0 || state.silentSinceMs > nowMs) nowMs else state.silentSinceMs
        if (!state.warned && nowMs - since >= CAMERA_SILENT_AFTER_MS) SilenceAction.WARN to SilenceState(since, warned = true)
        else SilenceAction.NONE to state.copy(silentSinceMs = since)
    }
}
