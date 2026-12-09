// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.net.HttpURLConnection
import kotlin.concurrent.thread

/**
 * Plays the camera's microphone (`/listen`, 16 kHz mono 16-bit) on the viewer phone.
 * Stops on [stop], on a dropped connection, or on an error ([onProblem], on its own thread);
 * [running] turns false so the screen can start a fresh one.
 */
class ListenPlayer(private val open: () -> HttpURLConnection, private val onProblem: (String) -> Unit) {
    @Volatile var running = false
        private set
    @Volatile private var stopped = false
    @Volatile private var conn: HttpURLConnection? = null

    fun start() {
        if (running) return
        running = true
        stopped = false
        thread(name = "listen-player", isDaemon = true) {
            try { play() } finally { running = false }
        }
    }

    /** Stop listening; closing the connection also wakes the thread if it's waiting for sound. */
    fun stop() {
        stopped = true
        disconnectInBackground(conn)   // stop() is called from the screen's thread (Android 7 crashed closing it there)
    }

    private fun play() {
        var track: AudioTrack? = null
        try {
            val c = open().apply { connectTimeout = 2_500; readTimeout = 5_000 }
            conn = c
            if (stopped) return
            when (val code = c.responseCode) {
                200 -> {}
                else -> { onProblem(problemOf(code, null)?.let { problemText(it) } ?: "Error $code"); return }
            }
            val minBuf = AudioTrack.getMinBufferSize(16_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder()
                    .setSampleRate(16_000).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minBuf, 9_600))          // ~300 ms: smooth without much delay
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .also { it.play() }
            val input = c.inputStream
            val buf = ByteArray(3_200)
            var carry = -1                                         // odd byte left over from the last read
            while (!stopped) {
                var off = 0
                if (carry >= 0) { buf[0] = carry.toByte(); off = 1; carry = -1 }
                val n = input.read(buf, off, buf.size - off)
                if (n < 0) break
                var total = off + n
                if (total % 2 == 1) { carry = buf[total - 1].toInt() and 0xFF; total-- }   // write whole samples only
                if (total > 0) track.write(buf, 0, total)
            }
        } catch (e: Exception) {
            if (!stopped) onProblem(problemText(problemOf(null, e) ?: ConnectProblem.UNREACHABLE))
        } finally {
            track?.let { try { it.stop() } catch (_: Exception) {}; it.release() }
            conn?.disconnect()
            conn = null
        }
    }
}
