// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** What the camera service should do after a [MotionClips.tick]. */
sealed class ClipAction {
    object None : ClipAction()
    object StartClip : ClipAction()
    data class EndClip(val startedAtMs: Long, val endedAtMs: Long) : ClipAction()
    /** Movement during a person's own recording: just note it. */
    data class Mark(val atMs: Long) : ClipAction()
}

/**
 * Decides when a motion clip starts and stops.
 *
 * Movement starts a clip; it ends [stopAfterMs] after the movement was last seen, so someone pausing
 * mid-room stays one clip. A person's own recording always wins: during it, movement only adds a
 * mark; their Stop ends a clip (and the room must be quiet for [quietAfterStopMs] before a new clip can start); their
 * Start turns a running clip into their recording.
 */
class MotionClips(private val stopAfterMs: Long = 10_000, private val quietAfterStopMs: Long = 5_000) {

    private var clipStartedAt = 0L
    private var lastMotionAt = 0L
    private var motionBefore = false
    private var suppressed = false   // after a manual Stop, until the room has been quiet for quietAfterStopMs
    private var quietSince = -1L     // when motion was last seen to stop (while suppressed); -1 = moving

    var clipRunning = false
        private set

    @Synchronized
    fun tick(nowMs: Long, motionNow: Boolean, watching: Boolean, manualRecording: Boolean): ClipAction {
        val risingEdge = motionNow && !motionBefore
        motionBefore = motionNow
        if (suppressed) {   // a brief gap (e.g. while a file is being saved) is not the room going quiet
            if (motionNow) quietSince = -1L
            else if (quietSince < 0) quietSince = nowMs
            else if (nowMs - quietSince >= quietAfterStopMs) suppressed = false
        }

        if (!watching) return if (clipRunning) end(nowMs) else ClipAction.None

        if (clipRunning) {
            if (motionNow) { lastMotionAt = nowMs; return ClipAction.None }
            return if (nowMs - lastMotionAt >= stopAfterMs) end(nowMs) else ClipAction.None
        }
        if (manualRecording) return if (risingEdge) ClipAction.Mark(nowMs) else ClipAction.None
        if (motionNow && !suppressed) {
            clipRunning = true
            clipStartedAt = nowMs
            lastMotionAt = nowMs
            return ClipAction.StartClip
        }
        return ClipAction.None
    }

    /** A person stopped the recording: any clip is over, with no action. */
    @Synchronized
    fun manualStopped(@Suppress("UNUSED_PARAMETER") nowMs: Long) {
        clipRunning = false
        suppressed = true
        quietSince = -1L
    }

    /** A person started recording: a running clip becomes their recording. */
    @Synchronized
    fun manualStarted() {
        clipRunning = false
    }

    private fun end(nowMs: Long): ClipAction {
        clipRunning = false
        return ClipAction.EndClip(clipStartedAt, nowMs)
    }
}
