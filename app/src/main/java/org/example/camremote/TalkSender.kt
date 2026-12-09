// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.net.HttpURLConnection
import kotlin.concurrent.thread

/**
 * The viewer's side of the walkie-talkie: records the microphone (16 kHz mono 16-bit) and streams
 * it to the camera's `/talk` until [stop]. Problems are reported through [onProblem] on the
 * sender's own thread — the caller posts them to the screen.
 */
class TalkSender(
    private val openTalk: () -> HttpURLConnection,     // POST /talk on the paired camera (see CameraLink)
    private val openStatus: () -> HttpURLConnection,   // GET /status
    private val onProblem: (String) -> Unit
) {
    @Volatile private var stopped = false
    @Volatile var running = false
        private set

    fun start() {
        if (running) return
        running = true
        stopped = false
        thread(name = "talk-sender", isDaemon = true) {
            try { send() } finally { running = false }
        }
    }

    /** Stop talking; the camera goes quiet as soon as the last piece has played. */
    fun stop() { stopped = true }

    @SuppressLint("MissingPermission")   // the screen asks for the microphone before starting us
    private fun send() {
        if (someoneElseTalking()) { onProblem("Someone else is talking"); return }
        val minBuf = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, 16_000, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuf * 2, 6_400))
        } catch (e: Exception) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            onProblem("Microphone not available")
            return
        }
        var c: HttpURLConnection? = null
        try {
            c = openTalk().apply {
                connectTimeout = 2_500; readTimeout = 5_000
                requestMethod = "POST"; doOutput = true
                setChunkedStreamingMode(3_200)                     // 100 ms of sound per piece
                setRequestProperty("Content-Type", "application/octet-stream")
            }
            rec.startRecording()
            val out = c.outputStream
            val buf = ByteArray(3_200)
            while (!stopped) {
                val n = rec.read(buf, 0, buf.size)
                if (n > 0) { out.write(buf, 0, n); out.flush() } else if (n < 0) break
            }
            out.close()
            when (c.responseCode) {
                200 -> {}
                409 -> onProblem("Someone else is talking")
                else -> onProblem(problemOf(c.responseCode, null)?.let { problemText(it) } ?: "Error ${c.responseCode}")
            }
        } catch (e: Exception) {
            // The camera hangs up straight away when it's busy, which looks like a broken connection.
            onProblem(if (someoneElseTalking()) "Someone else is talking" else problemText(problemOf(null, e) ?: ConnectProblem.UNREACHABLE))
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            rec.release()
            c?.disconnect()
        }
    }

    /** Asks the camera whether a talk is already going on (a tiny status request). */
    private fun someoneElseTalking(): Boolean = try {
        val s = openStatus().apply { connectTimeout = 2_500; readTimeout = 3_000 }
        val body = s.inputStream.bufferedReader().use { it.readText() }
        s.disconnect()
        body.contains("\"talking\":true") || Regex("\"sound\":\"").containsMatchIn(body)   // a voice or a sound is playing
    } catch (e: Exception) { false }
}
