// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.util.Locale

/** How long a recording is: "0:33", "10:00", or "1:02:03" (rounded to the nearest second). */
fun formatLength(ms: Long): String {
    val total = (ms + 500) / 1000
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

/** A recording's size, in whole MB ("5 MB"), or "< 1 MB". Uses 1 MB = 1024 × 1024 bytes, like free space. */
fun formatSize(bytes: Long): String {
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb < 1) "< 1 MB" else "${Math.round(mb)} MB"
}

/** The camera's free space: "Free space: 18.4 GB", or in MB below 1 GB. */
fun formatFree(mb: Long): String =
    if (mb >= 1024) String.format(Locale.US, "Free space: %.1f GB", mb / 1024.0) else "Free space: $mb MB"

/**
 * What's wrong with a `/recordings` reply, or null if it's fine. An older camera app doesn't know
 * `/recordings` and answers with its normal status instead, so that gets a clear message.
 */
fun recordingsReplyProblem(body: String): String? = when {
    "\"items\"" in body -> null
    "\"recording\"" in body -> "Camera app needs updating"
    else -> "Error"
}

/**
 * The message to show after tapping an attention sound. An older camera app answers `/sound` with
 * its normal status (no `"ok":true`), which would otherwise look like success.
 */
fun soundReplyProblem(code: Int, body: String, name: String): String = when (code) {
    200 -> if ("\"ok\":true" in body) "Played $name" else "Camera app needs updating"
    409 -> "Someone else is talking"
    403, 429 -> problemText(problemOf(code, null)!!)
    else -> "Error $code"
}
