// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Matrix
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView

/**
 * Pinch, drag and double-tap zoom for the live picture (0.9.1, viewer only). The picture fills the frame's width
 * at 1×; [zoom] (laptop-tested) keeps the limits. At 1× a one-finger drag is left to the scrolling screen.
 * Call [show] after every new picture.
 */
@SuppressLint("ClickableViewAccessibility")   // the picture has no click action; zoom is an extra, not the only way
class ZoomableImage(val image: ImageView, private val zoomLabel: TextView, private val zoom: ZoomPan = ZoomPan()) {
    private val m = Matrix()
    private fun w() = image.width.toFloat()
    private fun h() = image.height.toFloat()

    init {
        image.scaleType = ImageView.ScaleType.MATRIX
        image.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> zoom.reclamp(w(), h()); show() }
        val pinch = ScaleGestureDetector(image.context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean {
                zoom.pinch(d.scaleFactor, d.focusX, d.focusY, w(), h()); show(); return true
            }
        })
        val taps = GestureDetector(image.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (!zoom.zoomed || e2.pointerCount > 1) return false
                zoom.drag(-dx, -dy, w(), h()); show(); return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean { zoom.reset(); show(); return true }
        })
        image.setOnTouchListener { v, ev ->
            pinch.onTouchEvent(ev)
            taps.onTouchEvent(ev)
            // zoomed or two fingers: the picture keeps the touch; at 1× with one finger the screen may scroll
            v.parent?.requestDisallowInterceptTouchEvent(zoom.zoomed || ev.pointerCount > 1)
            true
        }
    }

    /** Draws the current picture at the current zoom, and updates the "2.0×" label. */
    fun show() {
        val d = image.drawable
        if (d != null && d.intrinsicWidth > 0 && w() > 0f) {
            val base = w() / d.intrinsicWidth
            m.setScale(base * zoom.scale, base * zoom.scale)
            m.postTranslate(zoom.offX, zoom.offY)
            image.imageMatrix = m
        }
        val text = zoom.label()
        zoomLabel.text = text ?: ""
        zoomLabel.visibility = if (text == null) android.view.View.GONE else android.view.View.VISIBLE
    }

    companion object {
        /** The picture in a frame with a small zoom label in its top-right corner. */
        fun frame(image: ImageView, label: TextView): FrameLayout = FrameLayout(image.context).apply {
            addView(image, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            label.setTextColor(Color.WHITE)
            label.setBackgroundColor(0x99000000.toInt())
            val pad = (6 * image.resources.displayMetrics.density).toInt()
            label.setPadding(pad, pad / 2, pad, pad / 2)
            addView(label, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END).apply { setMargins(pad, pad, pad, pad) })
        }
    }
}
