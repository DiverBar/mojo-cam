// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrCodeTest {
    private val text = pairUri(PairInfo("192.168.0.20:8765", newCameraKey(), "ab".repeat(32)))

    /** The QR code as a grey picture (black = 0, white = 255), each row [stride] bytes long. */
    private fun luma(size: Int, stride: Int = size): ByteArray {
        val m = qrMatrix(text, size)
        val out = ByteArray(stride * size) { 255.toByte() }
        for (y in 0 until size) for (x in 0 until size) if (m[x, y]) out[y * stride + x] = 0
        return out
    }

    @Test fun roundTrip() {
        assertEquals(text, decodeQr(luma(400), 400, 400))
    }

    @Test fun paddedRowStride() {
        assertEquals(text, decodeQr(luma(400, stride = 416), 400, 400, rowStride = 416))
    }

    // Bigger dots scan more easily (shaky hands, a phone held back to focus): short capitals-only v2 text at
    // level Q fits 45 dots, even for the longest home address. (The v1 text needed 53 dots at level M.)
    @Test fun codeIs45Dots() {   // 45 modules + 2×2 margin
        val t = pairUri(PairInfo("192.168.100.200:8765", newCameraKey(), fingerprintHex(ByteArray(8))))
        assertEquals(49, qrMatrix(t, 0).width)
    }

    // A thin crack across the middle of the code still reads. (A wide damaged area: make the code
    // smaller on the camera and drag it to a clear spot.)
    @Test fun readsThroughACrack() {
        val img = luma(400)
        for (y in 180 until 220) for (x in 0 until 400) img[y * 400 + x] = 255.toByte()   // ~4 dots wide
        assertEquals(text, decodeQr(img, 400, 400))
    }

    // About 1 in 50 codes doesn't read back with the default pattern; the camera must never show one of those.
    @Test fun everyCodeReadsBack() {
        val seeded = java.security.SecureRandom.getInstance("SHA1PRNG").apply { setSeed(42L) }
        val bad = (1..300).map { pairUri(PairInfo("192.168.0.20:8765", newCameraKey(seeded), fingerprintHex(ByteArray(8).also { b -> seeded.nextBytes(b) }))) }
            .filter { t ->
                val m = qrMatrix(t, 400)
                val img = ByteArray(400 * 400) { 255.toByte() }
                for (y in 0 until 400) for (x in 0 until 400) if (m[x, y]) img[y * 400 + x] = 0
                decodeQr(img, 400, 400) != t
            }
        assertEquals(emptyList<String>(), bad)
    }

    @Test fun blankImageIsNull() {
        assertNull(decodeQr(ByteArray(400 * 400) { 255.toByte() }, 400, 400))
    }
}
