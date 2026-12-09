// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaExtractor
import android.media.MediaRecorder
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer

/** Runs ON THE PHONE: writes short real MP4s with the phone's encoders and checks them. */
@RunWith(AndroidJUnit4::class)
class Mp4WriterTest {

    @get:Rule val mic: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val hub = MicHub({ AudioRecordSource() })   // the real microphone, shared like in the camera

    /** A plain grey 640x480 frame laid out like a camera frame (Y plane + interleaved U/V). */
    private fun grey(): YuvFrame {
        val y = ByteBuffer.allocateDirect(640 * 480).apply { while (hasRemaining()) put(128.toByte()); rewind() }
        val uv = ByteBuffer.allocateDirect(640 * 240).apply { while (hasRemaining()) put(128.toByte()); rewind() }
        return YuvFrame(640, 480, y, 640, uv, uv, 640, 2)
    }

    /**
     * Writes about [seconds] of 15 fps frames, timestamped with the real clock like
     * RecordingController does (so they line up with the mic, which records in real time).
     */
    private fun writeFrames(w: Mp4Writer, seconds: Double, t0: Long = System.nanoTime() / 1000) {
        val f = grey()
        while (System.nanoTime() / 1000 - t0 < seconds * 1_000_000) {
            w.writeFrame(f, System.nanoTime() / 1000 - t0)
            Thread.sleep(66)
        }
    }

    @Test fun videoOnly_writesPlayableMp4() {
        val f = File(ctx.cacheDir, "v.mp4")
        val w = Mp4Writer(FileDestination(f), 640, 480, 90, mic = null)
        writeFrames(w, 2.0); w.finish()
        val ex = MediaExtractor().apply { setDataSource(f.path) }
        assertEquals(1, ex.trackCount)
        val fmt = ex.getTrackFormat(0)
        assertEquals("video/avc", fmt.getString(MediaFormat.KEY_MIME))
        assertEquals(640, fmt.getInteger(MediaFormat.KEY_WIDTH))
        assertEquals(480, fmt.getInteger(MediaFormat.KEY_HEIGHT))
        assertTrue("duration ${fmt.getLong(MediaFormat.KEY_DURATION)}", fmt.getLong(MediaFormat.KEY_DURATION) >= 1_500_000)
        val rotation = MediaMetadataRetriever().apply { setDataSource(f.path) }
            .extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        assertEquals("90", rotation)
        assertTrue(w.bytesWritten > 0)
    }

    @Test fun withAudio_hasVideoAndAudioTracks() {
        val f = File(ctx.cacheDir, "va.mp4")
        val w = Mp4Writer(FileDestination(f), 640, 480, 0, mic = hub.join(176_400))
        writeFrames(w, 2.0); w.finish()
        val ex = MediaExtractor().apply { setDataSource(f.path) }
        val mimes = (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }.toSet()
        assertEquals(setOf("video/avc", "audio/mp4a-latm"), mimes)
    }

    @Test fun writeFrame_neverBlocks() {
        val w = Mp4Writer(FileDestination(File(ctx.cacheDir, "fast.mp4")), 640, 480, 0, mic = null)
        val f = grey()
        val t0 = SystemClock.elapsedRealtime()
        repeat(200) { w.writeFrame(f, it * 1_000L) }
        assertTrue(SystemClock.elapsedRealtime() - t0 < 10_000)
        w.finish()
    }

    /** Closing a file must be quick: it's the gap between one 10-minute file and the next. */
    @Test fun finish_isQuickAndSoundEndsWithVideo() {
        val f = File(ctx.cacheDir, "q.mp4")
        // Start the picture clock BEFORE building the writer, like RecordingController does: the writer's
        // sound clock starts when it's built, and building it takes ~0.4 s with this phone's hardware encoder.
        val clockStart = System.nanoTime() / 1000
        val w = Mp4Writer(FileDestination(f), 640, 480, 0, mic = hub.join(176_400))
        writeFrames(w, 2.0, clockStart)
        val t0 = SystemClock.elapsedRealtime()
        w.finish()
        val took = SystemClock.elapsedRealtime() - t0
        assertTrue("finish took $took ms", took < 700)
        val ex = MediaExtractor().apply { setDataSource(f.path) }
        val durations = (0 until ex.trackCount).map { ex.getTrackFormat(it).getLong(MediaFormat.KEY_DURATION) }
        assertTrue("track durations $durations", durations.max() - durations.min() < 200_000)
    }

    /** A mic whose start or reads fail, like after an audio-service crash (ERROR_DEAD_OBJECT = -6). */
    private class BrokenMic(private val failStart: Boolean) : MicSource {
        @Volatile var reads = 0
        override fun start() { if (failStart) throw IllegalStateException("mic start failed") }
        override fun read(buf: ByteArray, len: Int): Int { reads++; return -6 }
        override fun stop() {}
    }

    private fun assertHasVideo(f: File) {
        val ex = MediaExtractor().apply { setDataSource(f.path) }
        val mimes = (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }
        assertTrue("tracks $mimes", "video/avc" in mimes)
    }

    @Test fun micFailsToStart_videoIsStillSaved() {
        val f = File(ctx.cacheDir, "nomic.mp4")
        val w = Mp4Writer(FileDestination(f), 640, 480, 0, mic = MicHub({ BrokenMic(failStart = true) }).join(176_400))
        writeFrames(w, 2.0); w.finish()
        assertTrue("file was deleted", f.exists())
        assertHasVideo(f)
    }

    @Test fun deadMic_doesNotSpinAndVideoIsStillSaved() {
        val f = File(ctx.cacheDir, "deadmic.mp4")
        val mic = BrokenMic(failStart = false)
        val w = Mp4Writer(FileDestination(f), 640, 480, 0, mic = MicHub({ mic }).join(176_400))
        writeFrames(w, 2.0); w.finish()
        assertTrue("audio thread spun: ${mic.reads} reads in 2 s", mic.reads < 20)
        assertTrue("file was deleted", f.exists())
        assertHasVideo(f)
    }

    @Test fun finishTwice_isSafe() {
        val w = Mp4Writer(FileDestination(File(ctx.cacheDir, "x.mp4")), 640, 480, 0, mic = null)
        writeFrames(w, 0.5); w.finish(); w.finish()
    }

    @Test fun emptyFinish_discards_andFullFinish_publishes() {
        val events = mutableListOf<String>()
        fun dest(n: String) = object : SegmentDestination by FileDestination(File(ctx.cacheDir, n)) {
            override fun publish() { events += "publish $n" }
            override fun discard() { events += "discard $n" }
        }
        Mp4Writer(dest("empty.mp4"), 640, 480, 0, mic = null).finish()
        Mp4Writer(dest("full.mp4"), 640, 480, 0, mic = null).also { writeFrames(it, 1.0) }.finish()
        assertEquals(listOf("discard empty.mp4", "publish full.mp4"), events)
    }

    /** Someone listening while a file records: both get sound (one shared mic). */
    @Test fun recordingDuringListen_hasSound() {
        val f = File(ctx.cacheDir, "listen.mp4")
        val listener = hub.join(44_100, listener = true)
        val w = Mp4Writer(FileDestination(f), 640, 480, 0, mic = hub.join(176_400))
        var heard = 0
        val t = kotlin.concurrent.thread {
            val buf = ByteArray(4096)
            while (true) { val n = listener.read(buf, buf.size, 3_000); if (n <= 0) break; heard += n }
        }
        writeFrames(w, 2.0); w.finish()
        listener.close(); t.join(5_000)
        assertTrue("listener heard $heard bytes", heard > 44_100)   // > 0.5 s of sound
        val ex = MediaExtractor().apply { setDataSource(f.path) }
        val mimes = (0 until ex.trackCount).map { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME) }.toSet()
        assertEquals(setOf("video/avc", "audio/mp4a-latm"), mimes)
    }
}
