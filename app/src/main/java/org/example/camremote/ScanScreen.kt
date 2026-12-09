// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.util.Size
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Tries (nearly) every camera picture — sharp moments are short with a shaky hand — at most one every 50 ms,
 *  and reports each code once until another appears. */
class ScanGate {
    private var lastTry = Long.MIN_VALUE / 2
    private var lastText: String? = null

    fun tryNow(nowMs: Long): Boolean {
        if (nowMs - lastTry < 50) return false
        lastTry = nowMs
        return true
    }

    /** The text to report, or null when there is nothing new. */
    fun found(text: String?): String? {
        if (text == null || text == lastText) return null
        lastText = text
        return text
    }
}

/**
 * Shows the back camera in [preview] and reads QR codes from it. [onText] runs on the main thread,
 * once for each different code seen. Pictures are only looked at here, never saved or sent.
 */
/**
 * When the scanner asks the camera to focus on the middle again: every [periodMs], but not for
 * [tapPauseMs] after the person tapped somewhere to focus there.
 */
class RefocusTimer(private val periodMs: Long = 2_000, private val tapPauseMs: Long = 3_000) {
    private var next = Long.MIN_VALUE

    /** True when it's time to refocus on the middle (then waits [periodMs] for the next time). */
    fun due(nowMs: Long): Boolean {
        if (nowMs < next) return false
        next = nowMs + periodMs
        return true
    }

    fun tapped(nowMs: Long) { next = nowMs + tapPauseMs }
}

class QrScanner(
    private val owner: LifecycleOwner,
    private val ctx: Context,
    private val preview: PreviewView,
    private val onText: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val gate = ScanGate()
    private var worker: ExecutorService? = null
    private var provider: ProcessCameraProvider? = null
    @Volatile private var stopped = false
    private var camera: Camera? = null
    private val refocus = RefocusTimer()

    // Many phones' automatic focus gives up on a screen held close, so keep asking for focus on the middle.
    private val focusTick = object : Runnable {
        override fun run() {
            if (stopped) return
            if (refocus.due(System.currentTimeMillis())) focusAt(preview.width / 2f, preview.height / 2f)
            main.postDelayed(this, 500)
        }
    }

    /** Asks the camera to focus (and set brightness) at a point of the picture; ignored by fixed-focus cameras. */
    private fun focusAt(x: Float, y: Float) {
        val cam = camera ?: return
        if (preview.width == 0 || preview.height == 0) return
        try {
            val point = preview.meteringPointFactory.createPoint(x, y)
            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE)
                .setAutoCancelDuration(2, TimeUnit.SECONDS).build()
            cam.cameraControl.startFocusAndMetering(action)   // the result doesn't matter: the next try comes soon
        } catch (e: Exception) { }
    }

    @SuppressLint("ClickableViewAccessibility")   // a tap only focuses; the screen has normal buttons too
    fun start() {
        stopped = false
        preview.setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_UP) { refocus.tapped(System.currentTimeMillis()); focusAt(ev.x, ev.y) }
            true
        }
        val w = Executors.newSingleThreadExecutor().also { worker = it }
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (stopped) return@addListener
            val p = future.get().also { provider = it }
            // Preview and analysis use the same 4:3 shape, so the picture that is read always covers everything shown
            // on screen. (A 16:9 analysis picture in a portrait phone covered only a middle strip of the preview:
            // a code that filled the screen had a corner square outside it and was never read.)
            val shape = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .setResolutionStrategy(ResolutionStrategy(Size(1280, 960), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                .build()
            val show = Preview.Builder().setResolutionSelector(shape).build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val analysis = ImageAnalysis.Builder()
                .setResolutionSelector(shape)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            analysis.setAnalyzer(w) { image -> look(image) }
            p.unbindAll()
            camera = p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, show, analysis)
            main.post(focusTick)
        }, ContextCompat.getMainExecutor(ctx))
    }

    fun stop() {
        stopped = true
        main.removeCallbacks(focusTick)
        preview.setOnTouchListener(null)
        camera = null
        provider?.unbindAll(); provider = null
        worker?.shutdown(); worker = null
    }

    private fun look(image: ImageProxy) {
        image.use {
            if (stopped || !gate.tryNow(System.currentTimeMillis())) return
            val plane = it.planes[0]   // Y plane: the grey picture
            val buf = plane.buffer
            val bytes = ByteArray(buf.remaining()).also { b -> buf.get(b) }
            val text = gate.found(decodeQr(bytes, it.width, it.height, plane.rowStride)) ?: return
            main.post { if (!stopped) onText(text) }
        }
    }
}
