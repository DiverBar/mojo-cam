// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.nio.ByteBuffer

class YuvTest {

    // Real phones pad each row (rowStride > width), interleave U/V (pixelStride 2), and the
    // buffers stop right after the last real byte. The conversion must not read past the end.
    @Test fun convertsPaddedPlanesWithoutOverrun() {
        val y = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 0, 0, 5, 6, 7, 8))   // rowStride 6, last row unpadded
        val u = ByteBuffer.wrap(byteArrayOf(10, 0, 11))                      // pixelStride 2, last byte missing
        val v = ByteBuffer.wrap(byteArrayOf(20, 0, 21))
        val out = yuv420ToNv21(4, 2, y, 6, u, v, 4, 2)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11), out)
    }

    /** Same padded 4x2 planes as above, fresh buffers on every call. */
    private fun padded() = YuvFrame(
        4, 2,
        ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 0, 0, 5, 6, 7, 8)), 6,
        ByteBuffer.wrap(byteArrayOf(10, 0, 11)), ByteBuffer.wrap(byteArrayOf(20, 0, 21)), 4, 2
    )

    @Test fun nv12_putsUBeforeV() {
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 10, 20, 11, 21), yuvConvert(padded(), YuvLayout.NV12))
    }

    @Test fun i420_separatePlanes() {
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 10, 11, 20, 21), yuvConvert(padded(), YuvLayout.I420))
    }

    @Test fun nv21_matchesOldFunction() {
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11), yuvConvert(padded(), YuvLayout.NV21))
    }

    @Test fun chooseColorFormat_prefersSemiPlanar() {
        assertEquals(0x15, chooseColorFormat(intArrayOf(0x7f420888, 0x13, 0x15, 0x7f000789)))
        assertEquals(0x13, chooseColorFormat(intArrayOf(0x13, 0x7f000789)))
        assertNull(chooseColorFormat(intArrayOf(0x7f000789)))
    }

    @Test fun layoutFor_mapsFormats() {
        assertEquals(YuvLayout.NV12, layoutFor(0x15))
        assertEquals(YuvLayout.I420, layoutFor(0x13))
    }

    @Test fun convertsTightlyPackedPlanes() {
        val y = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
        val out = yuv420ToNv21(
            4, 2, y, 4,
            ByteBuffer.wrap(byteArrayOf(10, 11)), ByteBuffer.wrap(byteArrayOf(20, 21)), 2, 1
        )
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 20, 10, 21, 11), out)
    }
}
