// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** The phone's real microphone for the [MicHub]: 44.1 kHz mono 16-bit, the rate recordings use. */
class AudioRecordSource : MicSource {
    private val rec: AudioRecord

    init {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        @SuppressLint("MissingPermission")   // the camera only joins the hub when RECORD_AUDIO is granted
        val r = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 16_384))
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); throw IllegalStateException("mic unavailable") }
        rec = r
    }

    override fun start() = rec.startRecording()
    override fun read(buf: ByteArray, len: Int): Int = rec.read(buf, 0, len)
    override fun stop() {
        try { rec.stop() } catch (_: Exception) {}
        rec.release()
    }

    companion object { const val RATE = 44_100 }
}
