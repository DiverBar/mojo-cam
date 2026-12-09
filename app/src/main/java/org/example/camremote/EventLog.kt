// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.File

/**
 * One motion event: a clip of its own ([manual] false, [offsetSec] 0) or movement noted during a
 * person's recording ([manual] true, [offsetSec] = seconds into that file).
 */
data class MotionEvent(
    val id: Long, val timeMs: Long, val seconds: Long, val recording: String, val offsetSec: Long, val manual: Boolean
)

/** One line: id, time, seconds, recording, offset, manual (0/1), separated by tabs. */
fun formatEvent(e: MotionEvent): String =
    listOf(e.id, e.timeMs, e.seconds, e.recording.replace('\t', ' ').replace('\n', ' '), e.offsetSec, if (e.manual) 1 else 0)
        .joinToString("\t")

/** Reads events line by line; a line that doesn't parse (e.g. cut short by a power cut) is skipped. */
fun parseEvents(text: String): List<MotionEvent> = text.lineSequence().mapNotNull { line ->
    val p = line.split('\t')
    if (p.size != 6) return@mapNotNull null
    val id = p[0].toLongOrNull(); val time = p[1].toLongOrNull(); val secs = p[2].toLongOrNull(); val off = p[4].toLongOrNull()
    if (id == null || time == null || secs == null || off == null || p[3].isEmpty() || p[5] !in setOf("0", "1")) return@mapNotNull null
    MotionEvent(id, time, secs, p[3], off, p[5] == "1")
}.toList()

/** The newest [max] events. */
fun trimEvents(events: List<MotionEvent>, max: Int = 500): List<MotionEvent> =
    if (events.size <= max) events else events.sortedBy { it.timeMs }.takeLast(max)

/** Newest first, leaving out events whose recording no longer exists. */
fun eventsJson(events: List<MotionEvent>, existing: Set<String>): String = buildString {
    append('[')
    events.filter { it.recording in existing }.sortedByDescending { it.timeMs }.forEachIndexed { i, e ->
        if (i > 0) append(',')
        append("{\"id\":").append(e.id)
        append(",\"time\":").append(e.timeMs)
        append(",\"seconds\":").append(e.seconds)
        append(",\"recording\":\"").append(jsonEscape(e.recording)).append('"')
        append(",\"offset\":").append(e.offsetSec)
        append(",\"manual\":").append(e.manual)
        append('}')
    }
    append(']')
}

/** The camera phone's event list, kept in a small text file (written whole, via a temporary file). */
class EventStore(private val file: File) {

    @Synchronized
    fun all(): List<MotionEvent> = if (file.exists()) parseEvents(file.readText()) else emptyList()

    @Synchronized
    fun nextId(): Long = (all().maxOfOrNull { it.id } ?: 0L) + 1

    @Synchronized
    fun add(e: MotionEvent) {
        val kept = trimEvents(all() + e)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(kept.joinToString("\n") { formatEvent(it) } + "\n")
        if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
    }
}
