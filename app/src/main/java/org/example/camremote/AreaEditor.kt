// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** Where the upright picture sits inside a view, in view pixels. */
class ImageBox(val left: Float, val top: Float, val width: Float, val height: Float)

/** The picture scaled to fit the view without cropping, centred (bars on two sides if the shapes differ). */
fun fitCenter(viewW: Float, viewH: Float, imgW: Float, imgH: Float): ImageBox {
    val scale = minOf(viewW / imgW, viewH / imgH)
    val w = imgW * scale
    val h = imgH * scale
    return ImageBox((viewW - w) / 2, (viewH - h) / 2, w, h)
}

/**
 * A finger drag from (x0, y0) to (x1, y1) in view pixels → an area on the picture, 0..1, clamped to the
 * picture's edges; corners in any order. Null when it's too thin to be a real area (a tap, a slip).
 */
fun areaFromDrag(box: ImageBox, x0: Float, y0: Float, x1: Float, y1: Float): MotionArea? {
    fun nx(x: Float) = ((x - box.left) / box.width).coerceIn(0f, 1f)
    fun ny(y: Float) = ((y - box.top) / box.height).coerceIn(0f, 1f)
    val l = minOf(nx(x0), nx(x1)); val r = maxOf(nx(x0), nx(x1))
    val t = minOf(ny(y0), ny(y1)); val b = maxOf(ny(y0), ny(y1))
    if (r - l < MIN_AREA_SIZE || b - t < MIN_AREA_SIZE) return null
    return MotionArea(l, t, r - l, b - t)
}

/** The area under a tap at (x, y), the top-most (last drawn) one when they overlap; null if none. */
fun hitArea(box: ImageBox, areas: List<MotionArea>, x: Float, y: Float): Int? {
    val u = (x - box.left) / box.width
    val v = (y - box.top) / box.height
    return areas.indices.lastOrNull { i -> areas[i].let { u >= it.x && u <= it.x + it.w && v >= it.y && v <= it.y + it.h } }
}

/** An area as [left, top, right, bottom] in view pixels, for drawing. */
fun toView(box: ImageBox, a: MotionArea): FloatArray = floatArrayOf(
    box.left + a.x * box.width, box.top + a.y * box.height,
    box.left + (a.x + a.w) * box.width, box.top + (a.y + a.h) * box.height
)

/** Room for one more area? */
fun canAdd(areas: List<MotionArea>) = areas.size < MAX_AREAS
