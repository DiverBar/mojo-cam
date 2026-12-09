// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.nio.ByteBuffer

/** One camera frame in YUV_420_888 form: three planes (brightness Y, colour U and V), possibly padded. */
class YuvFrame(
    val width: Int, val height: Int,
    val y: ByteBuffer, val yRowStride: Int,
    val u: ByteBuffer, val v: ByteBuffer, val uvRowStride: Int, val uvPixelStride: Int
)

/**
 * Byte layouts that consumers want. All start with the full Y plane, then the colour:
 *  - NV21: V,U pairs  (Android's YuvImage -> JPEG)
 *  - NV12: U,V pairs  (video encoder "YUV420SemiPlanar")
 *  - I420: all U, then all V  (video encoder "YUV420Planar")
 */
enum class YuvLayout { NV21, NV12, I420 }

/** Video encoder colour formats we can feed (MediaCodecInfo.CodecCapabilities constants). */
private const val COLOR_YUV420_PLANAR = 0x13
private const val COLOR_YUV420_SEMIPLANAR = 0x15

/** Picks the encoder colour format to use, preferring semi-planar; null if none we can produce. */
fun chooseColorFormat(supported: IntArray): Int? = when {
    COLOR_YUV420_SEMIPLANAR in supported -> COLOR_YUV420_SEMIPLANAR
    COLOR_YUV420_PLANAR in supported -> COLOR_YUV420_PLANAR
    else -> null
}

fun layoutFor(colorFormat: Int): YuvLayout = when (colorFormat) {
    COLOR_YUV420_SEMIPLANAR -> YuvLayout.NV12
    COLOR_YUV420_PLANAR -> YuvLayout.I420
    else -> throw IllegalArgumentException("unsupported colour format 0x${colorFormat.toString(16)}")
}

/**
 * Copies a frame into one tightly packed array in the requested [layout].
 *
 * Uses absolute reads only, so buffer positions are left untouched and nothing past the last
 * real byte is ever read (phones often end a plane right after its final pixel).
 */
fun yuvConvert(f: YuvFrame, layout: YuvLayout): ByteArray {
    val w = f.width
    val h = f.height
    val ySize = w * h
    val cw = w / 2
    val ch = h / 2
    val out = ByteArray(ySize + 2 * cw * ch)
    var i = 0
    for (row in 0 until h) {
        val base = row * f.yRowStride
        for (col in 0 until w) out[i++] = f.y.get(base + col)
    }
    for (row in 0 until ch) {
        for (col in 0 until cw) {
            val src = row * f.uvRowStride + col * f.uvPixelStride
            val k = row * cw + col   // index of this colour sample
            when (layout) {
                YuvLayout.NV21 -> { out[ySize + 2 * k] = f.v.get(src); out[ySize + 2 * k + 1] = f.u.get(src) }
                YuvLayout.NV12 -> { out[ySize + 2 * k] = f.u.get(src); out[ySize + 2 * k + 1] = f.v.get(src) }
                YuvLayout.I420 -> { out[ySize + k] = f.u.get(src); out[ySize + cw * ch + k] = f.v.get(src) }
            }
        }
    }
    return out
}

/** Camera frame -> NV21 (kept for live view's JPEG path). */
fun yuv420ToNv21(
    width: Int, height: Int,
    y: ByteBuffer, yRowStride: Int,
    u: ByteBuffer, v: ByteBuffer, uvRowStride: Int, uvPixelStride: Int
): ByteArray = yuvConvert(YuvFrame(width, height, y, yRowStride, u, v, uvRowStride, uvPixelStride), YuvLayout.NV21)
