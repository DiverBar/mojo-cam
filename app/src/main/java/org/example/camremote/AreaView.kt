// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * Shows the camera's still picture with the motion areas on top. Drag to draw a new area; tap an area
 * to remove it. The geometry lives in AreaEditor.kt; this view only draws and reports touches.
 */
class AreaView(ctx: Context) : View(ctx) {

    var picture: Bitmap? = null
        set(v) { field = v; requestLayout(); invalidate() }
    var areas: List<MotionArea> = emptyList()
        set(v) { field = v; invalidate() }
    var onChanged: (() -> Unit)? = null
    /** Called when a drag would make a fifth area. */
    var onFull: (() -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val fill = Paint().apply { color = Color.argb(70, 255, 200, 0) }
    private val edge = Paint().apply { color = Color.rgb(255, 200, 0); style = Paint.Style.STROKE; strokeWidth = 3 * density }
    private val dragEdge = Paint(edge).apply { color = Color.WHITE }
    private var downX = 0f; private var downY = 0f; private var curX = 0f; private var curY = 0f
    private var dragging = false

    private fun box(): ImageBox? = picture?.let { fitCenter(width.toFloat(), height.toFloat(), it.width.toFloat(), it.height.toFloat()) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val p = picture
        val h = if (p == null) w * 3 / 4 else w * p.height / p.width   // as tall as the picture at full width
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        val p = picture ?: return
        val b = box() ?: return
        canvas.drawBitmap(p, null, RectF(b.left, b.top, b.left + b.width, b.top + b.height), null)
        for (a in areas) {
            val r = toView(b, a)
            canvas.drawRect(r[0], r[1], r[2], r[3], fill)
            canvas.drawRect(r[0], r[1], r[2], r[3], edge)
        }
        if (dragging) canvas.drawRect(minOf(downX, curX), minOf(downY, curY), maxOf(downX, curX), maxOf(downY, curY), dragEdge)
    }

    @SuppressLint("ClickableViewAccessibility")   // drawing needs press, move and release, not a click
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val b = box() ?: return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = ev.x; downY = ev.y; curX = ev.x; curY = ev.y; dragging = true; parent?.requestDisallowInterceptTouchEvent(true) }
            MotionEvent.ACTION_MOVE -> { curX = ev.x; curY = ev.y; invalidate() }
            MotionEvent.ACTION_UP -> {
                dragging = false
                val tap = abs(ev.x - downX) < 10 * density && abs(ev.y - downY) < 10 * density
                if (tap) {
                    hitArea(b, areas, ev.x, ev.y)?.let { i -> areas = areas.filterIndexed { j, _ -> j != i }; onChanged?.invoke() }
                } else {
                    val a = areaFromDrag(b, downX, downY, ev.x, ev.y)
                    if (a != null) {
                        if (canAdd(areas)) { areas = areas + a; onChanged?.invoke() } else onFull?.invoke()
                    }
                }
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { dragging = false; invalidate() }
        }
        return true
    }
}
