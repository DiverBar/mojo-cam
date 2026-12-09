// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.nio.ByteBuffer

/**
 * Writes one MP4 file from camera frames (and sound from [mic], if given) using software encoders.
 *
 * Frames arrive as plain bytes (never as camera surfaces): on the camera phone, letting the encoder
 * read camera surfaces crashes the media service. The video encoder is fed from the caller's thread
 * and never blocks it: if the encoder is busy, the frame is dropped. Sound runs on its own thread.
 *
 * MP4 files can only be started once every track's format is known, so samples that appear
 * before that are held briefly in memory and written as soon as the file starts.
 */
class Mp4Writer(
    private val dest: SegmentDestination,
    width: Int,
    height: Int,
    rotation: Int,
    private val mic: MicFeed?,                    // sound from the shared mic hub; null = video only
    fps: Int = 15,
    videoBitrate: Int = 1_000_000,
) : SegmentWriter {

    private companion object {
        const val SAMPLE_RATE = 44_100
        const val AUDIO_BITRATE = 64_000
        const val DRAIN_TIMEOUT_MS = 2_000L
        const val MAX_PENDING = 300
    }

    private class Pending(val video: Boolean, val data: ByteBuffer, val info: MediaCodec.BufferInfo)

    private val startUs = System.nanoTime() / 1000
    private val lock = Object()                       // guards the muxer and everything below it
    private val muxer = when (val t = dest.open()) {
        is MuxerTarget.Path -> MediaMuxer(t.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        is MuxerTarget.Fd -> MediaMuxer(t.fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)   // API 26+; only made on 29+
    }
    private var videoTrack = -1
    private var audioTrack = -1
    private var muxerStarted = false
    private val pending = ArrayList<Pending>()
    private var samplesWritten = 0

    @Volatile private var bytes = 0L
    override val bytesWritten: Long get() = bytes

    private val video: MediaCodec
    private val layout: YuvLayout
    private var lastVideoPts = -1L
    private var finished = false

    private val audio: MediaCodec?
    @Volatile private var audioRunning = false
    private var audioThread: Thread? = null
    private var expectedTracks: Int                   // guarded by lock; drops to 1 if sound gives up early

    init {
        muxer.setOrientationHint(rotation)

        val v = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        try {
            val caps = v.codecInfo.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC)
            val color = chooseColorFormat(caps.colorFormats)
                ?: throw IllegalStateException("no usable video colour format")
            layout = layoutFor(color)
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, color)
                setInteger(MediaFormat.KEY_BIT_RATE, videoBitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            v.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            v.start()
        } catch (e: Exception) {
            v.release(); muxer.release(); dest.discard()
            throw e
        }
        video = v

        // Sound is optional: no mic feed, or an encoder that won't start, means video only.
        var aac: MediaCodec? = null
        if (mic != null) {
            try {
                aac = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(
                        MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, 1).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, AUDIO_BITRATE)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
                        },
                        null, null, MediaCodec.CONFIGURE_FLAG_ENCODE
                    )
                    start()
                }
            } catch (_: Exception) {
                aac?.release()
                aac = null
            }
        }
        audio = aac
        expectedTracks = if (audio != null) 2 else 1
        if (audio != null && mic != null) {
            audioRunning = true
            audioThread = Thread({ audioLoop(mic, audio) }, "Mp4Writer-audio").apply { start() }
        } else {
            mic?.close()
        }
    }

    // ---- video (caller's thread) -------------------------------------------------------------

    override fun writeFrame(frame: YuvFrame, ptsUs: Long) {
        if (finished) return
        val idx = video.dequeueInputBuffer(0)
        if (idx >= 0) {
            val data = yuvConvert(frame, layout)
            val buf = video.getInputBuffer(idx) ?: throw IllegalStateException("no encoder input buffer")
            buf.clear()
            if (data.size > buf.capacity()) throw IllegalStateException("frame larger than encoder buffer")
            buf.put(data)
            val pts = if (ptsUs > lastVideoPts) ptsUs else lastVideoPts + 1   // must always increase
            lastVideoPts = pts
            video.queueInputBuffer(idx, 0, data.size, pts, 0)
        }
        // idx < 0: encoder busy -> this frame is dropped rather than making the camera wait
        drain(video, isVideo = true, untilEnd = false)
    }

    // ---- sound (own thread) ------------------------------------------------------------------

    private fun audioLoop(feed: MicFeed, aac: MediaCodec) {
        // Timestamps come from counting samples (always moving forward), anchored to the clock once.
        // Using the clock for every chunk wobbles, and the encoder rejects sound that goes backwards.
        val bytesPerSecond = SAMPLE_RATE * 2L
        var anchorUs = -1L          // file time of the first sample
        var bytesSoFar = 0L
        var lastPts = 0L
        val chunk = ByteArray(4096)
        var n = 0                   // bytes in `chunk` still waiting for room in the encoder
        try {
            while (audioRunning) {
                if (n == 0) {
                    // -1 = the mic failed (e.g. the phone's audio service died) or the feed closed:
                    // give up on sound instead of looping flat out; the video keeps going
                    n = feed.read(chunk, chunk.size, 100)
                    if (n < 0) throw IllegalStateException("mic feed ended")
                }
                val idx = if (n > 0) aac.dequeueInputBuffer(10_000) else -1   // busy encoder: keep the chunk, retry
                if (idx >= 0) {
                    val buf = aac.getInputBuffer(idx)!!
                    buf.clear()
                    buf.put(chunk, 0, minOf(n, buf.capacity()))
                    if (anchorUs < 0 && n > 0) {
                        // the first samples started "n bytes of sound" before now
                        anchorUs = maxOf(0L, System.nanoTime() / 1000 - startUs - n * 1_000_000L / bytesPerSecond)
                    }
                    val pts = maxOf(anchorUs, 0L) + bytesSoFar * 1_000_000L / bytesPerSecond
                    bytesSoFar += n
                    lastPts = maxOf(anchorUs, 0L) + bytesSoFar * 1_000_000L / bytesPerSecond   // end of this chunk
                    aac.queueInputBuffer(idx, 0, n, pts, 0)
                    n = 0
                }
                drain(aac, isVideo = false, untilEnd = false)
            }
            val idx = aac.dequeueInputBuffer(100_000)
            if (idx >= 0) aac.queueInputBuffer(idx, 0, 0, lastPts + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(aac, isVideo = false, untilEnd = true)
        } catch (_: Exception) {
            audioGaveUp()   // sound failed; the video keeps going
        } finally {
            feed.close()          // leaves the hub; the mic itself stays open for other users
            try { aac.stop() } catch (_: Exception) {}
            aac.release()
        }
    }

    // ---- shared ------------------------------------------------------------------------------

    /** Moves finished output from [codec] into the file. With [untilEnd], waits for end of stream. */
    private fun drain(codec: MediaCodec, isVideo: Boolean, untilEnd: Boolean) {
        val info = MediaCodec.BufferInfo()
        val deadline = System.currentTimeMillis() + DRAIN_TIMEOUT_MS
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, if (untilEnd) 10_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER ->
                    if (!untilEnd || System.currentTimeMillis() > deadline) return
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> addTrack(isVideo, codec.outputFormat)
                idx >= 0 -> {
                    val buf = codec.getOutputBuffer(idx)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (buf != null && info.size > 0 && !isConfig) writeSample(isVideo, buf, info)
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    private fun addTrack(isVideo: Boolean, format: MediaFormat) = synchronized(lock) {
        if (muxerStarted) return
        if (isVideo) videoTrack = muxer.addTrack(format) else audioTrack = muxer.addTrack(format)
        startMuxerIfReady()
    }

    /**
     * Sound stopped for good. If its track was never added, the file must not wait for it
     * (it would never start and the video would be lost): continue as a video-only file.
     */
    private fun audioGaveUp() = synchronized(lock) {
        if (muxerStarted || audioTrack >= 0) return
        expectedTracks = 1
        pending.removeAll { !it.video }
        startMuxerIfReady()
    }

    /** Call with lock held. */
    private fun startMuxerIfReady() {
        val added = (if (videoTrack >= 0) 1 else 0) + (if (audioTrack >= 0) 1 else 0)
        if (added == expectedTracks && !muxerStarted) {
            muxer.start()
            muxerStarted = true
            for (p in pending) write(p.video, p.data, p.info)
            pending.clear()
        }
    }

    private fun writeSample(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) = synchronized(lock) {
        if (muxerStarted) {
            write(isVideo, buf, info)
        } else if (pending.size < MAX_PENDING) {
            // copy: the codec reuses its buffer once released
            val copy = ByteBuffer.allocate(info.size)
            buf.position(info.offset); buf.limit(info.offset + info.size)
            copy.put(buf); copy.flip()
            val i = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            pending += Pending(isVideo, copy, i)
        }
    }

    private fun write(isVideo: Boolean, buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        muxer.writeSampleData(if (isVideo) videoTrack else audioTrack, buf, info)
        bytes += info.size
        samplesWritten++
    }

    override fun finish() {
        if (finished) return
        finished = true
        try {
            val idx = video.dequeueInputBuffer(500_000)
            if (idx >= 0) video.queueInputBuffer(idx, 0, 0, lastVideoPts + 1, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(video, isVideo = true, untilEnd = true)
        } catch (_: Exception) {}
        audioRunning = false
        audioThread?.join(DRAIN_TIMEOUT_MS + 1_000)
        try { video.stop() } catch (_: Exception) {}
        video.release()
        synchronized(lock) {
            if (muxerStarted) try { muxer.stop() } catch (_: Exception) {}
            try { muxer.release() } catch (_: Exception) {}   // release() retries stop() and can throw again
            if (!muxerStarted || samplesWritten == 0) dest.discard()   // nothing useful was recorded
            else dest.publish()
        }
    }
}
