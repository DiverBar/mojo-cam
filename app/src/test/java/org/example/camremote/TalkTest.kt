// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class TalkTest {

    private fun chunked(vararg parts: ByteArray): ByteArray =
        parts.joinToString("") { "${Integer.toHexString(it.size)}\r\n${String(it, Charsets.ISO_8859_1)}\r\n" }
            .plus("0\r\n\r\n").toByteArray(Charsets.ISO_8859_1)

    private fun waitUntil(cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 2000
        while (!cond() && System.currentTimeMillis() < end) Thread.sleep(10)
        assertTrue("condition not met", cond())
    }

    @Test fun chunked_decodesSeveralChunks() {
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5),
            ChunkedInputStream(ByteArrayInputStream(chunked(byteArrayOf(1, 2), byteArrayOf(3, 4, 5)))).readBytes())
    }

    @Test fun chunked_ignoresExtensions() {
        assertArrayEquals(byteArrayOf(7),
            ChunkedInputStream(ByteArrayInputStream("1;x=y\r\n\u0007\r\n0\r\n\r\n".toByteArray(Charsets.ISO_8859_1))).readBytes())
    }

    @Test fun chunked_truncated_endsCleanly() {
        val b = chunked(ByteArray(10) { 9 })
        assertEquals(5, ChunkedInputStream(ByteArrayInputStream(b.copyOf(8))).readBytes().size)   // "a\r\n" + 5 of 10 bytes
    }

    @Test fun chunked_badSize_endsCleanly() {
        assertEquals(0, ChunkedInputStream(ByteArrayInputStream("zz\r\nhello".toByteArray())).readBytes().size)
    }

    class FakeSpeaker : Speaker {
        val log = mutableListOf<String>()
        val bytes = ByteArrayOutputStream()
        override fun start() { log += "start" }
        override fun write(pcm: ByteArray, len: Int) { bytes.write(pcm, 0, len) }
        override fun stop() { log += "stop" }
    }

    @Test fun session_playsAllBytesInOrder_thenDone() {
        val s = FakeSpeaker()
        val data = ByteArray(10_000) { it.toByte() }
        assertEquals(TalkResult.DONE, TalkSession(s).run(ByteArrayInputStream(data)))
        assertArrayEquals(data, s.bytes.toByteArray())
        assertEquals(listOf("start", "stop"), s.log)
    }

    @Test fun session_idle_stopsAndRestores() {
        val s = FakeSpeaker()
        val body = object : InputStream() {
            var n = 0
            override fun read() = 0
            override fun read(b: ByteArray, o: Int, l: Int): Int = if (n++ == 0) 100 else throw SocketTimeoutException()
        }
        assertEquals(TalkResult.IDLE, TalkSession(s).run(body))
        assertEquals(listOf("start", "stop"), s.log)
    }

    @Test fun session_truncatedBody_stopsAndRestores() {
        val s = FakeSpeaker()
        assertEquals(TalkResult.DONE, TalkSession(s).run(ChunkedInputStream(ByteArrayInputStream("a\r\n12345".toByteArray()))))
        assertEquals(listOf("start", "stop"), s.log)
    }

    @Test fun session_limit() {
        var now = 0L
        val s = FakeSpeaker()
        val body = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, o: Int, l: Int): Int { now += 1_000; return 100 }
        }
        assertEquals(TalkResult.LIMIT, TalkSession(s, clock = { now }, limitMs = 60_000).run(body))
        assertEquals(listOf("start", "stop"), s.log)
    }

    @Test fun session_secondTalker_busy() {
        val s = FakeSpeaker()
        val gate = CountDownLatch(1)
        val session = TalkSession(s)
        val slow = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, o: Int, l: Int): Int { gate.await(); return -1 }
        }
        val t = thread { session.run(slow) }
        waitUntil { session.isTalking }
        assertEquals(TalkResult.BUSY, session.run(ByteArrayInputStream(ByteArray(10))))
        gate.countDown(); t.join()
        assertEquals(listOf("start", "stop"), s.log)
    }

    @Test fun session_reportsWhatIsPlaying() {
        val states = mutableListOf<String?>()
        val session = TalkSession(FakeSpeaker(), onState = { states += it })
        session.run(ByteArrayInputStream(ByteArray(100)))                      // a voice talk
        session.run(ByteArrayInputStream(ByteArray(100)), what = "chime")      // an attention sound
        assertEquals(listOf<String?>("talk", null, "chime", null), states)
    }

    @Test fun session_busy_reportsNothing() {
        val states = mutableListOf<String?>()
        val gate = CountDownLatch(1)
        val session = TalkSession(FakeSpeaker(), onState = { synchronized(states) { states += it } })
        val slow = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, o: Int, l: Int): Int { gate.await(); return -1 }
        }
        val t = thread { session.run(slow) }
        waitUntil { session.isTalking }
        assertEquals(TalkResult.BUSY, session.run(ByteArrayInputStream(ByteArray(10)), what = "beep"))
        gate.countDown(); t.join()
        assertEquals(listOf<String?>("talk", null), synchronized(states) { states.toList() })
    }
}
