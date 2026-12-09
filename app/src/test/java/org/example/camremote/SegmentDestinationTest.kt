// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SegmentDestinationTest {

    @Test fun file_discardDeletes() {
        val f = File.createTempFile("rec", ".mp4")
        FileDestination(f).discard()
        assertFalse(f.exists())
    }

    @Test fun file_publishCallsBack() {
        val f = File.createTempFile("rec", ".mp4")
        var got: File? = null
        FileDestination(f) { got = it }.publish()
        assertEquals(f, got)
        assertTrue(f.exists())
        f.delete()
    }

    @Test fun file_openGivesPath() {
        val f = File("x/rec_1.mp4")
        val t = FileDestination(f).open()
        assertTrue(t is MuxerTarget.Path)
        assertEquals(f.path, (t as MuxerTarget.Path).path)
        assertEquals("rec_1.mp4", FileDestination(f).name)
    }
}
