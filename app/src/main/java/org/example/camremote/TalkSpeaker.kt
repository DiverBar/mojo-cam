// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack

/**
 * The camera phone's speaker for the walkie-talkie: plays 16 kHz mono 16-bit sound as it arrives.
 * Turns the media volume up to 80 % for the talk if it's lower, and puts it back afterwards.
 */
class AudioTrackSpeaker(ctx: Context) : Speaker {
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var track: AudioTrack? = null
    private var savedVolume = -1

    override fun start() {
        val stream = AudioManager.STREAM_MUSIC
        savedVolume = audio.getStreamVolume(stream)
        val target = audio.getStreamMaxVolume(stream) * 8 / 10
        if (savedVolume < target) audio.setStreamVolume(stream, target, 0)
        val minBuf = AudioTrack.getMinBufferSize(16_000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(16_000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBuf, 6_400))       // ~200 ms: small delay, few dropouts
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.play() }
    }

    override fun write(pcm: ByteArray, len: Int) {
        track?.write(pcm, 0, len)
    }

    override fun stop() {
        track?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        track = null
        if (savedVolume >= 0) {
            try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, savedVolume, 0) } catch (_: Exception) {}
        }
        savedVolume = -1
    }
}
