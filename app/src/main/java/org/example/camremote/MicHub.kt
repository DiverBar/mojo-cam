// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.Closeable
import java.io.InputStream
import kotlin.concurrent.thread

/** A microphone: [read] blocks until sound is available; a negative result means the mic failed. */
interface MicSource {
    fun start()
    fun read(buf: ByteArray, len: Int): Int
    fun stop()
}

/** One user's copy of the microphone sound. */
interface MicFeed : Closeable {
    /** Copies up to [len] bytes: >0 = bytes copied, 0 = nothing within [timeoutMs], -1 = mic failed or feed closed. */
    fun read(buf: ByteArray, len: Int, timeoutMs: Long): Int
}

/**
 * The camera phone's one and only microphone reader. Android won't reliably let an app read the
 * mic twice at once, so the recorder and every listener [join] here and each gets its own copy.
 *
 * The mic opens when the first feed joins and closes [lingerMs] after the last one leaves (so the
 * short gap between two 10-minute recording files doesn't close and reopen it). A feed that falls
 * behind loses its oldest sound rather than holding anyone else up.
 */
class MicHub(
    private val open: () -> MicSource,
    private val lingerMs: Long = 2_000,
    private val onListeners: (Int) -> Unit = {}
) {
    private val lock = Object()
    private val feeds = mutableListOf<Feed>()
    private var reader: Thread? = null

    @Volatile var micOpen = false
        private set
    @Volatile private var stopNow = false

    val listeners: Int get() = synchronized(lock) { feeds.count { it.listener } }

    fun join(maxQueuedBytes: Int, listener: Boolean = false): MicFeed {
        stopNow = false
        val f = Feed(maxQueuedBytes, listener)
        val count = synchronized(lock) {
            feeds += f
            if (reader == null) reader = thread(name = "mic-hub", isDaemon = true) { runReader() }
            feeds.count { it.listener }
        }
        if (listener) onListeners(count)
        return f
    }

    private fun leave(f: Feed) {
        val count = synchronized(lock) {
            if (!feeds.remove(f)) return
            feeds.count { it.listener }
        }
        if (f.listener) onListeners(count)
    }

    /** The mic failed: every current feed ends (-1 once drained) and leaves; a later join starts afresh. */
    private fun failAll() {
        val gone = synchronized(lock) { feeds.toList().also { feeds.clear() } }
        gone.forEach { it.fail() }
        if (gone.any { it.listener }) onListeners(0)
    }

    /** Switch the mic off now (the camera service is stopping): every feed ends, no linger. */
    fun shutdown() {
        stopNow = true
        failAll()
    }

    private fun runReader() {
        val src = try {
            open().also { it.start() }
        } catch (e: Exception) {
            failAll()
            finishReader()
            return
        }
        micOpen = true
        val buf = ByteArray(4096)                 // ≈ 46 ms at 44.1 kHz mono 16-bit
        var idleSince = -1L
        try {
            while (true) {
                if (stopNow) break
                val targets = synchronized(lock) { feeds.toList() }
                if (targets.isEmpty()) {
                    val now = System.currentTimeMillis()
                    if (idleSince < 0) idleSince = now
                    if (now - idleSince >= lingerMs) break
                } else {
                    idleSince = -1L
                }
                val n = src.read(buf, buf.size)   // keep reading while lingering, so the mic doesn't overflow
                if (n < 0) { failAll(); break }
                if (n > 0) {
                    val piece = buf.copyOf(n)
                    targets.forEach { it.offer(piece) }
                }
            }
        } catch (e: Exception) {
            failAll()
        } finally {
            try { src.stop() } catch (_: Exception) {}
            micOpen = false
            finishReader()
        }
    }

    /** This reader is done; if someone joined while it was shutting down, start a fresh one. */
    private fun finishReader() {
        synchronized(lock) {
            reader = null
            if (feeds.isNotEmpty()) reader = thread(name = "mic-hub", isDaemon = true) { runReader() }
        }
    }

    private inner class Feed(private val maxQueued: Int, val listener: Boolean) : MicFeed {
        private val queue = ArrayDeque<ByteArray>()
        private var queued = 0
        private var current: ByteArray? = null
        private var pos = 0
        private var failed = false
        private var closed = false

        fun offer(piece: ByteArray) = synchronized(this) {
            if (closed) return
            queue.addLast(piece)
            queued += piece.size
            while (queued > maxQueued && queue.size > 1) queued -= queue.removeFirst().size   // drop oldest
            (this as Object).notifyAll()
        }

        fun fail() = synchronized(this) { failed = true; (this as Object).notifyAll() }

        override fun read(buf: ByteArray, len: Int, timeoutMs: Long): Int = synchronized(this) {
            val end = System.currentTimeMillis() + timeoutMs
            while (current == null && queue.isEmpty()) {
                if (closed || failed) return -1
                val left = end - System.currentTimeMillis()
                if (left <= 0) return 0
                (this as Object).wait(left)
            }
            if (closed) return -1
            val c = current ?: queue.removeFirst().also { queued -= it.size; current = it; pos = 0 }
            val n = minOf(len, c.size - pos)
            System.arraycopy(c, pos, buf, 0, n)
            pos += n
            if (pos >= c.size) current = null
            n
        }

        override fun close() {
            synchronized(this) {
                if (closed) return
                closed = true
                (this as Object).notifyAll()
            }
            leave(this)
        }
    }
}

/**
 * Changes 16-bit mono sound from [fromRate] to [toRate] (e.g. 44.1 kHz → 16 kHz for listening),
 * keeping state between calls so a stream can be fed piece by piece. A light 3-sample average
 * smooths the sound before picking the new samples, so high hiss doesn't fold back as noise.
 */
class Resampler(fromRate: Int, toRate: Int) {
    private val step = fromRate.toDouble() / toRate   // input samples per output sample
    private var r1 = 0                                // last two raw input samples (for smoothing)
    private var r2 = 0
    private var last = 0.0                            // last smoothed sample of the previous piece
    private var pos = 1.0                             // where the next output sample falls (0 = `last`)
    private var odd: Int = -1                         // a leftover byte if a piece had an odd length

    fun process(pcm: ByteArray, len: Int): ByteArray {
        var bytes = pcm
        var count = len
        if (odd >= 0) {                               // finish the half sample from last time
            bytes = ByteArray(len + 1).also { it[0] = odd.toByte(); System.arraycopy(pcm, 0, it, 1, len) }
            count = len + 1
            odd = -1
        }
        if (count % 2 == 1) { odd = bytes[count - 1].toInt() and 0xFF; count-- }
        val n = count / 2
        val s = DoubleArray(n + 1)
        s[0] = last
        for (i in 0 until n) {
            val raw = (bytes[2 * i + 1].toInt() shl 8) or (bytes[2 * i].toInt() and 0xFF)
            s[i + 1] = (raw + r1 + r2) / 3.0
            r2 = r1; r1 = raw
        }
        val out = java.io.ByteArrayOutputStream(((n / step) + 2).toInt() * 2)
        while (pos <= n) {
            val i = pos.toInt()
            val frac = pos - i
            val v = if (i >= n) s[n] else s[i] + (s[i + 1] - s[i]) * frac
            val x = v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out.write(x and 0xFF); out.write((x shr 8) and 0xFF)
            pos += step
        }
        pos -= n
        last = s[n]
        return out.toByteArray()
    }
}

/**
 * The endless body of a `/listen` reply: the microphone [feed] turned into 16 kHz sound.
 * Closing it (the viewer went away) closes the feed, so the hub can switch the mic off.
 */
class ListenStream(private val feed: MicFeed, private val resampler: Resampler) : InputStream() {
    @Volatile private var closed = false
    private val raw = ByteArray(4096)
    private var buf = ByteArray(0)
    private var pos = 0

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos >= buf.size) {
            if (closed) return -1
            val n = feed.read(raw, raw.size, 1_000)
            if (n < 0) return -1
            if (n > 0) { buf = resampler.process(raw, n); pos = 0 }
        }
        val n = minOf(len, buf.size - pos)
        System.arraycopy(buf, pos, b, off, n)
        pos += n
        return n
    }

    override fun close() {
        closed = true
        feed.close()
    }
}
