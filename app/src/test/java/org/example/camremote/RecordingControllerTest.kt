// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer

class RecordingControllerTest {

    /** Stand-in for the real MP4 writer: remembers what it was given. */
    private inner class FakeWriter(val dest: SegmentDestination) : SegmentWriter {
        val frames = mutableListOf<Long>()
        var finished = false
        override val bytesWritten: Long get() = frames.size * 1000L
        override fun writeFrame(frame: YuvFrame, ptsUs: Long) {
            if (throwOnWrite) throw RuntimeException("boom")
            frames += ptsUs
        }
        override fun finish() { finished = true }
    }

    private var now = 0L                      // fake clock, microseconds
    private var noSpace = false
    private var throwOnWrite = false
    private val writers = mutableListOf<FakeWriter>()
    private val created = mutableListOf<Triple<Int, Int, Int>>()
    private val errors = mutableListOf<String>()
    private var fileNo = 0

    private val frame = YuvFrame(
        640, 480, ByteBuffer.allocate(1), 640, ByteBuffer.allocate(1), ByteBuffer.allocate(1), 320, 1
    )

    private fun controller(policy: SegmentPolicy = SegmentPolicy()) = RecordingController(
        nextDestination = { if (noSpace) null else FileDestination(File("seg${fileNo++}.mp4")) },
        newWriter = { f, w, h, r -> created += Triple(w, h, r); FakeWriter(f).also { writers += it } },
        onError = { errors += it },
        policy = policy,
        fps = 15,
        nowUs = { now }
    )

    private val c by lazy { controller() }

    @Test fun framesIgnoredWhenNotRecording() {
        c.onFrame(frame, 0, 90)
        assertTrue(writers.isEmpty())
    }

    @Test fun firstFrameCreatesWriterWithSizeAndRotation() {
        c.start(); c.onFrame(frame, 0, 90)
        assertEquals(listOf(Triple(640, 480, 90)), created)
    }

    @Test fun thinsTo15fps() {
        c.start()
        repeat(10) { c.onFrame(frame, it * 33_333_333L, 0) }
        assertEquals(5, writers[0].frames.size)
    }

    @Test fun ptsStartsAtZeroPerSegment() {
        now = 5_000_000
        c.start(); c.onFrame(frame, 0, 0)
        assertEquals(0L, writers[0].frames[0])
    }

    @Test fun rollsOverAfterMaxDuration() {
        val c = controller(SegmentPolicy(1_000_000, Long.MAX_VALUE))
        c.start()
        for (i in 0..37) { now = i * 66_667L; c.onFrame(frame, i * 66_666_667L, 0) }   // ~2.5 s
        assertTrue(writers.size >= 2)
        assertTrue(writers[0].finished)
        assertFalse(writers.last().finished)
    }

    @Test fun stop_finishesWriterAndIgnoresLaterFrames() {
        c.start(); c.onFrame(frame, 0, 0); c.stop(); c.onFrame(frame, 100_000_000, 0)
        assertTrue(writers[0].finished)
        assertEquals(1, writers[0].frames.size)
        assertFalse(c.isRecording)
    }

    @Test fun startStopStart_makesTwoFinishedFiles() {
        c.start(); c.onFrame(frame, 0, 0); c.stop()
        c.start(); c.onFrame(frame, 200_000_000, 0); c.stop()
        assertEquals(2, writers.size)
        assertTrue(writers.all { it.finished })
    }

    @Test fun writerThrows_stopsAndReportsError() {
        throwOnWrite = true
        c.start(); c.onFrame(frame, 0, 0)
        assertFalse(c.isRecording)
        assertTrue(errors.single().contains("boom"))
        assertTrue(writers[0].finished)
    }

    @Test fun noStorage_reportsAndStops() {
        noSpace = true
        c.start(); c.onFrame(frame, 0, 0)
        assertFalse(c.isRecording)
        assertEquals(listOf("storage almost full, stopped"), errors)
    }

    @Test fun writerGetsTheDestination() {
        c.start(); c.onFrame(frame, 0, 90)
        assertEquals("seg0.mp4", writers[0].dest.name)
    }

    // A motion marker during a person's recording needs the open file's name and when it started.
    @Test fun currentFile_namesOpenFile() {
        assertEquals(null, c.currentFile)
        now = 5_000_000
        c.start(); c.onFrame(frame, 0, 90)
        assertEquals("seg0.mp4" to 5_000L, c.currentFile)
        c.stop()
        assertEquals(null, c.currentFile)
    }
}
