// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * The camera's notification line, e.g. "Recording 0:12:34 · Talking… · Someone is listening".
 * The phone's screen is usually off, so the always-visible notification is where this matters.
 */
fun notificationText(
    recording: Boolean, seconds: Long, talking: Boolean, listeners: Int, sound: String? = null, watching: Boolean = false,
    motion: Boolean = false
): String = buildString {
    append(if (recording) "Recording ${String.format("%d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)}" else "Ready")
    if (recording && motion) append(" · Motion")
    if (watching && !recording) append(" · Watching for motion")
    if (talking) append(" · Talking…")
    if (sound != null) append(" · Playing $sound…")
    if (listeners > 0) append(" · Someone is listening")
}

/** After a recording saves to the Gallery again, the "saving to private folder" note is out of date; other errors stay. */
fun clearedError(current: String?): String? =
    if (current?.startsWith("saving to private folder") == true) null else current

/** Short words for the Camera screen's status line. */
fun cameraModeText(mode: CameraMode): String = when (mode) {
    CameraMode.OFF -> "camera asleep"
    CameraMode.WATCHING -> "camera watching"
    CameraMode.ON -> "camera on"
}

/** Motion words for the viewer's status line; nulls (an older camera that doesn't send them) say nothing. */
fun motionStatusLines(watching: Boolean?, motionClip: Boolean?, tooDark: Boolean?): List<String> = buildList {
    if (motionClip == true) add("Motion recording")
    else if (watching == true) add("Watching for motion")
    if (tooDark == true) add("Too dark to watch for motion")
}

/** Where the status line's "RECORDING h:mm:ss" part ends (to show it in red), or null when it isn't recording. */
fun recordingLineEnd(statusText: String): Int? =
    if (!statusText.startsWith("RECORDING ")) null
    else statusText.indexOf('\n').let { if (it < 0) statusText.length else it }
