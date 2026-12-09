// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Unpacks an HTTP "chunked" body: the viewer doesn't know in advance how long it will talk, so it
 * sends its voice as `<size in hex>\r\n<bytes>\r\n` pieces, ending with a `0` piece.
 * A broken or cut-off body simply ends (-1); it never throws for bad framing.
 * A read timeout from [source] passes through, so the caller can tell "the viewer went quiet".
 */
class ChunkedInputStream(private val source: InputStream) : InputStream() {
    private var remaining = 0L       // bytes left in the current piece
    private var started = false
    private var ended = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (ended) return -1
        if (remaining == 0L && !nextPiece()) return -1
        val n = source.read(b, off, minOf(len.toLong(), remaining).toInt())
        if (n < 0) { ended = true; return -1 }          // cut off mid-piece
        remaining -= n
        return n
    }

    /** Moves to the next piece; false at the end (the `0` piece, a cut-off, or garbage). */
    private fun nextPiece(): Boolean {
        if (started && readLine() == null) return end()   // the \r\n after the previous piece
        started = true
        val line = readLine() ?: return end()
        val size = line.substringBefore(';').trim().toLongOrNull(16) ?: return end()
        if (size <= 0) return end()
        remaining = size
        return true
    }

    private fun end(): Boolean { ended = true; return false }

    private fun readLine(): String? {
        val sb = StringBuilder()
        while (true) {
            val c = source.read()
            if (c < 0) return null
            if (c == '\n'.code) break
            if (sb.length > 256) return null
            if (c != '\r'.code) sb.append(c.toChar())
        }
        return sb.toString()
    }
}

/** Something that can play the viewer's voice. The phone's real one is AudioTrackSpeaker. */
interface Speaker {
    /** Turn the volume up if needed and get ready to play. */
    fun start()
    fun write(pcm: ByteArray, len: Int)
    /** Stop playing and put the volume back as it was. */
    fun stop()
}

enum class TalkResult { DONE, IDLE, LIMIT, BUSY }

/**
 * One viewer talking through the camera's speaker, with the safety catches:
 * only one talker at a time, stop when the voice stops arriving (a read timeout on [run]'s body),
 * stop after [limitMs], and always switch the speaker off again however it ends.
 */
class TalkSession(
    private val speaker: Speaker,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val limitMs: Long = 60_000,
    private val onState: (String?) -> Unit = {}     // "talk", a sound's name, or null when the speaker is free
) {
    private val active = AtomicBoolean(false)

    val isTalking: Boolean get() = active.get()

    /** Plays [body]; [what] names an attention sound (null = someone talking). */
    fun run(body: InputStream, what: String? = null): TalkResult {
        if (!active.compareAndSet(false, true)) return TalkResult.BUSY
        onState(what ?: "talk")
        try {
            try {
                speaker.start()
                val startedAt = clock()
                val buf = ByteArray(3200)                    // 100 ms of 16 kHz 16-bit mono
                while (true) {
                    val n = try {
                        body.read(buf)
                    } catch (e: SocketTimeoutException) {
                        return TalkResult.IDLE               // voice stopped arriving
                    } catch (e: IOException) {
                        return TalkResult.IDLE               // connection dropped (Wi-Fi off, app closed)
                    }
                    if (n < 0) return TalkResult.DONE
                    if (n > 0) speaker.write(buf, n)
                    if (clock() - startedAt >= limitMs) return TalkResult.LIMIT
                }
            } finally {
                speaker.stop()                               // always: speaker off, volume restored
            }
        } finally {
            active.set(false)
            onState(null)
        }
    }
}
