// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

/**
 * MJPEG = a never-ending HTTP reply made of JPEG pictures, one after another.
 * Each picture ("part") starts with a boundary line and a few header lines:
 *
 *   --camremoteframe
 *   Content-Type: image/jpeg
 *   Content-Length: 12345      <- how many picture bytes follow
 *   X-Rotation: 90             <- degrees the viewer should turn it
 *   (blank line)
 *   <12345 bytes of JPEG>
 */
const val MJPEG_BOUNDARY = "camremoteframe"

/** Biggest picture we accept; anything larger means the stream is broken. */
private const val MAX_FRAME_BYTES = 8 * 1024 * 1024
private const val MAX_LINE_BYTES = 1024

/** One picture wrapped as an MJPEG part, ready to write to the viewer. */
fun mjpegPart(jpeg: ByteArray, rotation: Int): ByteArray {
    val header = "--$MJPEG_BOUNDARY\r\n" +
        "Content-Type: image/jpeg\r\n" +
        "Content-Length: ${jpeg.size}\r\n" +
        "X-Rotation: $rotation\r\n\r\n"
    return header.toByteArray(Charsets.ISO_8859_1) + jpeg + "\r\n".toByteArray(Charsets.ISO_8859_1)
}

/**
 * `/live?fps=N`: a viewer away from home asks for fewer pictures (less mobile data, gentler on the S6's
 * network chip). N is clamped to 1..10 per second; missing or junk = 10, as for viewers before 0.8.
 * Returns the gap between pictures in milliseconds (100..1000).
 */
fun liveIntervalMs(fps: String?): Long {
    val n = fps?.trim()?.toIntOrNull() ?: return 100
    return 1000L / n.coerceIn(1, 10)
}

/** Reads pictures back out of an MJPEG stream (used by the remote/viewer side). */
class MjpegReader(input: InputStream) {
    private val data = DataInputStream(input)
    private var seq = 0L

    /** The next picture, or null when the stream ends or is cut off mid-picture. */
    fun nextFrame(): Frame? {
        var length = -1
        var rotation = 0
        var inHeaders = false
        while (true) {
            val line = readLine() ?: return null
            if (line.isEmpty()) {
                if (inHeaders) break else continue          // blank line ends the headers
            }
            if (line.startsWith("--")) continue              // boundary line
            inHeaders = true
            val colon = line.indexOf(':')
            if (colon < 0) continue
            val value = line.substring(colon + 1).trim()
            when (line.substring(0, colon).trim().lowercase()) {
                "content-length" -> length = value.toIntOrNull() ?: return null
                "x-rotation" -> rotation = value.toIntOrNull() ?: 0
            }
        }
        if (length < 0 || length > MAX_FRAME_BYTES) return null
        val jpeg = ByteArray(length)
        try {
            data.readFully(jpeg)
        } catch (e: EOFException) {
            return null
        }
        seq++
        return Frame(seq, jpeg, rotation)
    }

    /** One text line without its "\r\n"; null at end of stream or if the line is absurdly long. */
    private fun readLine(): String? {
        val sb = StringBuilder()
        while (true) {
            val b = data.read()
            if (b < 0) return null
            if (b == '\n'.code) break
            if (sb.length >= MAX_LINE_BYTES) return null
            sb.append(b.toChar())
        }
        if (sb.endsWith("\r")) sb.setLength(sb.length - 1)
        return sb.toString()
    }
}

/**
 * The endless body of a `/live` reply: MJPEG parts, one per new camera frame.
 *
 * Before each wait it calls [FrameHub.touch], so the camera keeps making pictures while someone
 * is watching. Sends at most one frame per [frameIntervalMs]. When the viewer goes away the web
 * server closes this stream; after that [read] returns -1 and the camera is no longer touched,
 * so it stops encoding pictures ~3 s later.
 */
class MjpegInputStream(
    private val hub: FrameHub,
    private val frameIntervalMs: Long = 100,
    private val waitMs: Long = 2000
) : InputStream() {
    @Volatile private var closed = false
    private var buf = ByteArray(0)
    private var pos = 0
    private var lastSeq = 0L
    private var lastSentNanos = 0L

    override fun read(): Int {
        if (!fill()) return -1
        return buf[pos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, n)
        pos += n
        return n
    }

    override fun available(): Int = if (closed) 0 else buf.size - pos

    override fun close() { closed = true }

    /** Makes sure there are unread bytes in [buf]; false once closed. */
    private fun fill(): Boolean {
        while (!closed && pos >= buf.size) {
            val waitLeftMs = (lastSentNanos + frameIntervalMs * 1_000_000 - System.nanoTime()) / 1_000_000
            if (lastSentNanos != 0L && waitLeftMs > 0) Thread.sleep(waitLeftMs)
            if (closed) break
            hub.touch()
            val f = hub.awaitNewer(lastSeq, waitMs) ?: continue
            buf = mjpegPart(f.jpeg, f.rotation)
            pos = 0
            lastSeq = f.seq
            lastSentNanos = System.nanoTime()
        }
        return !closed
    }
}
