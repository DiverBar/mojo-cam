// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/**
 * The QR code for [text] as a [size]×[size] grid of black (true) and white squares. Error correction Q
 * (reads with about 25% hidden, e.g. a crack across it); the short capitals-only pairing text keeps it at
 * 45 dots. On a badly cracked screen the code can still be made smaller and dragged to a clear spot.
 * Now and then a code doesn't read back with the default pattern, so the code is checked by reading
 * it back here at the size it is drawn, and drawn with another of the 8 QR mask patterns when needed.
 */
fun qrMatrix(text: String, size: Int): BitMatrix = encodeQr(text, size, workingMask(text, size))

/** null = the default pattern reads back; otherwise the first mask pattern that does. Checked at the size
 *  it will be drawn (a code that reads at one size can fail at another), at least 300 px. */
private fun workingMask(text: String, size: Int): Int? {
    val check = maxOf(size, 300)
    if (readsBack(encodeQr(text, check, null), text, check)) return null
    return (0..7).firstOrNull { readsBack(encodeQr(text, check, it), text, check) }
}

private fun encodeQr(text: String, size: Int, mask: Int?): BitMatrix {
    val hints = mutableMapOf<EncodeHintType, Any>(
        EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q, EncodeHintType.MARGIN to 2
    )
    if (mask != null) hints[EncodeHintType.QR_MASK_PATTERN] = mask
    return QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, hints)
}

private fun readsBack(m: BitMatrix, text: String, size: Int): Boolean {
    val img = ByteArray(size * size) { 255.toByte() }
    for (y in 0 until size) for (x in 0 until size) if (m[x, y]) img[y * size + x] = 0
    return decodeQr(img, size, size) == text
}

/**
 * Looks for a QR code in a grey picture (the camera's Y plane: one byte per pixel, rows
 * [rowStride] bytes apart). Returns its text, or null when there is none to read.
 */
fun decodeQr(luma: ByteArray, width: Int, height: Int, rowStride: Int = width): String? = try {
    val source = PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false)
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (e: ReaderException) {
    null
}
