// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class MicHubTest {

    /** Pretend microphone: piece k is 4 096 bytes all equal to k (mod 256), about every 5 ms. */
    class FakeSource(private val failAfter: Int = Int.MAX_VALUE) : MicSource {
        @Volatile var started = false
        @Volatile var stopped = false
        @Volatile var pieces = 0
        override fun start() { started = true }
        override fun read(buf: ByteArray, len: Int): Int {
            Thread.sleep(5)
            if (pieces >= failAfter) return -6
            java.util.Arrays.fill(buf, 0, len, (pieces++ and 0xFF).toByte())
            return len
        }
        override fun stop() { stopped = true }
    }

    private fun waitUntil(ms: Long = 2_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(5)
        assertTrue("condition not met within $ms ms", cond())
    }

    /** Reads whole pieces from a feed and returns the piece numbers seen. */
    private fun readPieces(f: MicFeed, count: Int): List<Int> {
        val out = mutableListOf<Int>()
        val buf = ByteArray(4096)
        while (out.size < count) {
            var got = 0
            while (got < 4096) {
                val n = f.read(buf, 4096 - got, 2_000)
                assertTrue("feed ended early", n >= 0)
                if (n > 0) { if (got == 0) out += buf[0].toInt() and 0xFF; got += n }
            }
        }
        return out
    }

    @Test fun mic_opensOnFirstFeed_closesAfterLastFeedLeaves() {
        val src = FakeSource()
        val hub = MicHub({ src }, lingerMs = 100)
        assertFalse(hub.micOpen)
        val f = hub.join(100_000)
        waitUntil { src.started && hub.micOpen }
        f.close()
        waitUntil(1_000) { src.stopped && !hub.micOpen }
    }

    @Test fun everyFeed_getsEveryPieceInOrder() {
        val hub = MicHub({ FakeSource() })
        val a = hub.join(1_000_000)
        val b = hub.join(1_000_000)
        val pa = readPieces(a, 5)
        val pb = readPieces(b, 5)
        assertEquals(List(5) { pa[0] + it }, pa)            // in order, nothing missing
        assertEquals(List(5) { pb[0] + it }, pb)
        assertTrue("b started ${pb[0] - pa[0]} pieces after a", pb[0] - pa[0] in 0..1)   // b joined a moment later
        a.close(); b.close()
    }

    @Test fun slowFeed_doesNotBlockOthers() {
        val hub = MicHub({ FakeSource() })
        val slow = hub.join(8_192)
        val fast = hub.join(1_000_000)
        val pf = readPieces(fast, 20)
        assertEquals(List(20) { pf[0] + it }, pf)
        val ps = readPieces(slow, 2)
        assertTrue("slow feed kept old pieces: $ps", ps[0] >= pf.last() - 2)
        slow.close(); fast.close()
    }

    @Test fun micError_failsFeeds_thenReopens() {
        val sources = mutableListOf<FakeSource>()
        val hub = MicHub({ FakeSource(failAfter = 3).also { sources += it } })
        val f = hub.join(1_000_000)
        val buf = ByteArray(4096)
        var n: Int
        do { n = f.read(buf, 4096, 2_000) } while (n > 0)
        assertEquals(-1, n)
        val g = hub.join(1_000_000)
        waitUntil { sources.size == 2 && sources[1].started }
        g.close(); f.close()
    }

    @Test fun openFails_feedFailsAtOnce() {
        val hub = MicHub({ throw IllegalStateException("busy") })
        assertEquals(-1, hub.join(10_000).read(ByteArray(10), 10, 500))
    }

    @Test fun listeners_countedAndReported() {
        val seen = mutableListOf<Int>()
        val hub = MicHub({ FakeSource() }, onListeners = { synchronized(seen) { seen += it } })
        val rec = hub.join(100_000)
        val l = hub.join(44_100, listener = true)
        assertEquals(1, hub.listeners)
        l.close(); rec.close()
        assertEquals(0, hub.listeners)
        assertEquals(listOf(1, 0), synchronized(seen) { seen.toList() })
    }

    @Test fun resampler_lengthRatio() {
        val out = Resampler(44_100, 16_000).process(ByteArray(88_200), 88_200)
        assertTrue("got ${out.size / 2} samples", out.size / 2 in 15_990..16_010)
    }

    @Test fun resampler_keepsPitch() {
        val tone = ByteArray(88_200)
        for (i in 0 until 44_100) {
            val v = (10_000 * sin(2 * PI * 440 * i / 44_100)).toInt()
            tone[2 * i] = (v and 0xFF).toByte(); tone[2 * i + 1] = (v shr 8).toByte()
        }
        val r = Resampler(44_100, 16_000)
        val out = java.io.ByteArrayOutputStream()
        var off = 0
        while (off < tone.size) { val len = minOf(4096, tone.size - off); out.write(r.process(tone.copyOfRange(off, off + len), len)); off += len }
        val b = out.toByteArray()
        val s = IntArray(b.size / 2) { (b[2 * it + 1].toInt() shl 8) or (b[2 * it].toInt() and 0xFF) }
        val crossings = (1 until s.size).count { (s[it - 1] < 0) != (s[it] < 0) }
        assertTrue("crossings $crossings", crossings in 862..898)
    }

    class FakeFeed : MicFeed {
        var closed = false
        override fun read(buf: ByteArray, len: Int, timeoutMs: Long): Int = if (closed) -1 else 0
        override fun close() { closed = true }
    }

    @Test fun listenStream_closesFeed() {
        val feed = FakeFeed()
        val s = ListenStream(feed, Resampler(44_100, 16_000))
        s.close()
        assertTrue(feed.closed)
        assertEquals(-1, s.read())
    }

    /** Reads until the feed ends; returns the final result (-1 when it ended). */
    private fun drainUntilEnd(f: MicFeed): Int {
        val buf = ByteArray(4096)
        while (true) { val n = f.read(buf, buf.size, 2_000); if (n <= 0) return n }
    }

    @Test fun shutdown_failsFeedsAndClosesMic() {
        val src = FakeSource()
        val hub = MicHub({ src }, lingerMs = 10_000)
        val f = hub.join(100_000)
        waitUntil { hub.micOpen }
        hub.shutdown()
        assertEquals(-1, drainUntilEnd(f))
        waitUntil(1_000) { src.stopped && !hub.micOpen }
    }
}
