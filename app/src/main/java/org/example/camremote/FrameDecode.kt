// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix

/**
 * Turns a live-view JPEG into a picture ready to show, turned upright by [rotation] degrees
 * (phone cameras usually capture sideways). Returns null if the bytes aren't a valid image.
 */
fun decodeFrame(jpeg: ByteArray, rotation: Int): Bitmap? {
    val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size) ?: return null
    if (rotation % 360 == 0) return bmp
    val m = Matrix().apply { postRotate(rotation.toFloat()) }
    val turned = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
    if (turned !== bmp) bmp.recycle()
    return turned
}
