// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.graphics.Bitmap
import java.net.HttpURLConnection
import kotlin.concurrent.thread

/**
 * Plays the camera's `/live` MJPEG stream on the remote phone.
 *
 * One connection, many pictures: a background thread reads pictures as they arrive and hands
 * each one to [onFrame]. If anything goes wrong it reports through [onProblem] and stops;
 * [running] turns false so the screen can start a fresh viewer (it does so about once a second).
 * Both callbacks run on the viewer's own thread — the caller must post to the UI thread.
 */
class LiveViewer(
    val tag: String,                                   // which camera (no key in it); a new tag means a new viewer
    private val open: () -> HttpURLConnection,         // opens /live on the paired camera (see CameraLink)
    private val onFrame: (Bitmap) -> Unit,
    private val onProblem: (String) -> Unit
) {
    @Volatile var running = false
        private set
    @Volatile private var stopped = false
    @Volatile private var conn: HttpURLConnection? = null

    fun start() {
        if (running) return
        running = true
        stopped = false
        thread(name = "live-viewer", isDaemon = true) {
            try { play() } finally { running = false }
        }
    }

    /** Stops playing; closing the connection also wakes the thread if it's waiting for data. */
    fun stop() {
        stopped = true
        disconnectInBackground(conn)   // stop() is called from the screen's thread (Android 7 crashed closing it there)
    }

    private fun play() {
        var answered = false   // the camera replied, so a later timeout means "no pictures", not "unreachable"
        try {
            val c = open()
            conn = c
            if (stopped) return
            c.readTimeout = maxOf(5000, c.readTimeout)   // CameraLink already set the (home or away) timeouts
            when (val code = c.responseCode) {
                200 -> answered = true
                else -> { onProblem(problemOf(code, null)?.let { problemText(it) } ?: "error $code"); return }
            }
            val reader = MjpegReader(c.inputStream)
            while (!stopped) {
                val f = reader.nextFrame() ?: break
                val bmp = decodeFrame(f.jpeg, f.rotation)
                if (stopped) break
                if (bmp != null) onFrame(bmp) else onProblem("bad picture received")
            }
            if (!stopped) onProblem("connection lost, reconnecting…")
        } catch (e: java.net.SocketTimeoutException) {
            if (!stopped) onProblem(if (answered) "no picture from camera" else "not connected")
        } catch (e: Exception) {
            if (!stopped) onProblem(problemOf(null, e)?.takeIf { it != ConnectProblem.UNREACHABLE }?.let { problemText(it) } ?: "not connected")
        } finally {
            conn?.disconnect()
            conn = null
        }
    }
}
