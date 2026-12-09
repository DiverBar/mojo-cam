// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class MjpegTest {

    @Test fun part_hasExactHeader() {
        val p = String(mjpegPart(byteArrayOf(65, 66), 270), Charsets.ISO_8859_1)
        assertEquals("--camremoteframe\r\nContent-Type: image/jpeg\r\nContent-Length: 2\r\nX-Rotation: 270\r\n\r\nAB\r\n", p)
    }

    @Test fun reader_roundTripsTwoFrames() {
        val r = MjpegReader(ByteArrayInputStream(mjpegPart(byteArrayOf(1, 2, 3), 90) + mjpegPart(byteArrayOf(4), 0)))
        val a = r.nextFrame()!!; assertArrayEquals(byteArrayOf(1, 2, 3), a.jpeg); assertEquals(90, a.rotation); assertEquals(1L, a.seq)
        val b = r.nextFrame()!!; assertArrayEquals(byteArrayOf(4), b.jpeg); assertEquals(0, b.rotation)
        assertNull(r.nextFrame())
    }

    @Test fun reader_truncatedFrame_returnsNull() {
        val whole = mjpegPart(byteArrayOf(1, 2, 3, 4, 5), 0)
        assertNull(MjpegReader(ByteArrayInputStream(whole.copyOf(whole.size - 4))).nextFrame())
    }

    @Test fun liveIntervalDefaultsToTenFps() {
        assertEquals(100L, liveIntervalMs(null)); assertEquals(100L, liveIntervalMs(""))
    }

    @Test fun liveIntervalThreeFps() { assertEquals(333L, liveIntervalMs("3")) }

    @Test fun liveIntervalClamps() {
        assertEquals(1000L, liveIntervalMs("0")); assertEquals(1000L, liveIntervalMs("-5"))
        assertEquals(100L, liveIntervalMs("1000")); assertEquals(100L, liveIntervalMs("abc"))
        assertEquals(200L, liveIntervalMs(" 5 "))
    }

    @Test fun stream_emitsPartsAndStopsTouchingAfterClose() {
        var now = 0L
        val hub = FrameHub(clock = { now }, activeWindowMs = 3000).apply { publish(byteArrayOf(7, 7), 90) }
        val s = MjpegInputStream(hub, frameIntervalMs = 0, waitMs = 50)
        val f = MjpegReader(s).nextFrame()!!
        assertArrayEquals(byteArrayOf(7, 7), f.jpeg); assertTrue(hub.wanted())
        s.close(); assertEquals(-1, s.read())
        now = 3001; assertFalse(hub.wanted())
    }
}
