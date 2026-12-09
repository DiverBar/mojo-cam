// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.Closeable
import java.io.InputStream

/** One finished recording on the camera phone, as the viewer's list shows it. */
data class RecordingInfo(
    val id: Long,
    val name: String,
    val takenMs: Long,
    val durationMs: Long,
    val sizeBytes: Long
)

/** An open recording file; [streamFrom] reads it starting at any byte. Close when done. */
interface OpenedRecording : Closeable {
    val size: Long
    fun streamFrom(offset: Long): InputStream
}

/** The camera's own recordings: list them, or open one by id (null = not one of ours). */
interface RecordingLibrary {
    fun list(): List<RecordingInfo>
    fun open(id: Long): OpenedRecording?

    companion object {
        /** No recordings at all (e.g. in tests that don't need any). */
        val NONE: RecordingLibrary = object : RecordingLibrary {
            override fun list(): List<RecordingInfo> = emptyList()
            override fun open(id: Long): OpenedRecording? = null
        }
    }
}

/** Which bytes of a file a video player asked for (the HTTP "Range" header). */
sealed class ByteRange {
    object Whole : ByteRange()
    data class Part(val start: Long, val end: Long) : ByteRange()   // both inclusive
    object Unsatisfiable : ByteRange()
}

/**
 * Reads a `Range: bytes=…` header for a file of [size] bytes.
 * Anything we don't understand means "send the whole file", which is always allowed.
 */
fun parseRange(header: String?, size: Long): ByteRange {
    val spec = header?.trim()?.takeIf { it.startsWith("bytes=") }?.removePrefix("bytes=") ?: return ByteRange.Whole
    if (',' in spec) return ByteRange.Whole                       // several pieces at once: not supported
    val dash = spec.indexOf('-')
    if (dash < 0) return ByteRange.Whole
    val a = spec.substring(0, dash).trim()
    val b = spec.substring(dash + 1).trim()
    if (a.isEmpty()) {                                             // "-500" = the last 500 bytes
        val n = b.toLongOrNull() ?: return ByteRange.Whole
        if (size == 0L || n <= 0) return ByteRange.Unsatisfiable
        return ByteRange.Part(maxOf(0, size - n), size - 1)
    }
    val start = a.toLongOrNull() ?: return ByteRange.Whole
    val end = if (b.isEmpty()) size - 1 else (b.toLongOrNull() ?: return ByteRange.Whole)
    if (start >= size) return ByteRange.Unsatisfiable             // asks for bytes the file doesn't have
    if (end < start) return ByteRange.Whole
    return ByteRange.Part(start, minOf(end, size - 1))
}

/** The `/recordings` reply, e.g. {"freeMb":…,"recordingNow":…,"recordingSeconds":…,"items":[…]}. */
fun recordingsJson(items: List<RecordingInfo>, freeMb: Long, recordingNow: Boolean, recordingSeconds: Long): String =
    buildString {
        append("{\"freeMb\":").append(freeMb)
        append(",\"recordingNow\":").append(recordingNow)
        append(",\"recordingSeconds\":").append(recordingSeconds)
        append(",\"items\":[")
        items.forEachIndexed { i, r ->
            if (i > 0) append(',')
            append("{\"id\":").append(r.id)
            append(",\"name\":\"").append(jsonEscape(r.name)).append('"')
            append(",\"takenMs\":").append(r.takenMs)
            append(",\"durationMs\":").append(r.durationMs)
            append(",\"sizeBytes\":").append(r.sizeBytes)
            append('}')
        }
        append("]}")
    }

internal fun jsonEscape(s: String): String = buildString {
    for (c in s) when {
        c == '"' -> append("\\\"")
        c == '\\' -> append("\\\\")
        c < ' ' -> append(String.format("\\u%04x", c.code))
        else -> append(c)
    }
}
