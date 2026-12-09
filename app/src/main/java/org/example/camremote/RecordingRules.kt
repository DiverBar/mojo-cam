// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * Keeps about [fps] frames per second out of whatever the camera delivers (usually ~30).
 *
 * A frame is kept when at least 3/4 of a frame interval has passed since the last kept one;
 * the 1/4 slack stops small timing jitter from making it skip two frames in a row.
 */
class FrameThinner(fps: Int) {
    private val minGapNs = 1_000_000_000L / fps * 3 / 4
    private var lastNs: Long? = null

    fun accept(timestampNs: Long): Boolean {
        val last = lastNs
        if (last != null && timestampNs - last < minGapNs) return false
        lastNs = timestampNs
        return true
    }

    /** Forget the last kept frame, e.g. when a new recording starts. */
    fun reset() { lastNs = null }
}

/** When to close the current file and start a new one: after [maxDurationUs] or [maxBytes]. */
class SegmentPolicy(
    val maxDurationUs: Long = 600_000_000L,     // 10 minutes
    val maxBytes: Long = 3_800_000_000L         // stay under the FAT32 4 GB file limit on SD cards
) {
    fun shouldRollOver(elapsedUs: Long, bytesWritten: Long): Boolean =
        elapsedUs >= maxDurationUs || bytesWritten >= maxBytes
}
