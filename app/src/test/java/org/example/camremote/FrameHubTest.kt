// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

class FrameHubTest {

    @Test fun wanted_onlyWithinWindowAfterTouch() {
        var now = 0L
        val hub = FrameHub(clock = { now }, activeWindowMs = 3000)
        assertFalse(hub.wanted())
        hub.touch(); assertTrue(hub.wanted())
        now = 2999; assertTrue(hub.wanted())
        now = 3001; assertFalse(hub.wanted())
    }

    @Test fun publish_keepsNewestWithIncreasingSeq() {
        val hub = FrameHub()
        assertNull(hub.latest())
        hub.publish(byteArrayOf(1, 2), 90)
        assertEquals(1L, hub.latest()!!.seq)
        assertArrayEquals(byteArrayOf(1, 2), hub.latest()!!.jpeg)
        assertEquals(90, hub.latest()!!.rotation)
        hub.publish(byteArrayOf(3), 0)
        assertEquals(2L, hub.latest()!!.seq)
        assertArrayEquals(byteArrayOf(3), hub.latest()!!.jpeg)
    }

    @Test fun awaitNewer_returnsExistingNewerFrame() { val h = FrameHub(); h.publish(byteArrayOf(1), 0); assertEquals(1L, h.awaitNewer(0, 10)!!.seq) }

    @Test fun awaitNewer_timesOutWithNull() { assertNull(FrameHub().awaitNewer(0, 50)) }

    @Test fun awaitNewer_wakesOnPublish() {
        val h = FrameHub(); thread { Thread.sleep(50); h.publish(byteArrayOf(2), 0) }
        assertArrayEquals(byteArrayOf(2), h.awaitNewer(0, 2000)!!.jpeg)
    }
}
