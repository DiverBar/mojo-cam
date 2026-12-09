// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** Writes one video file. The real one is Mp4Writer; tests use a fake. */
interface SegmentWriter {
    /** [ptsUs] = microseconds since this file started. */
    fun writeFrame(frame: YuvFrame, ptsUs: Long)
    val bytesWritten: Long
    fun finish()
}

/**
 * Decides what happens while recording: which frames get written, when a new file starts,
 * and what to do on errors. It never touches Android APIs itself, so it can be unit-tested.
 *
 * Called from the main thread (start/stop) and the camera's frame thread (onFrame),
 * so every public method is synchronized.
 */
class RecordingController(
    private val nextDestination: () -> SegmentDestination?,                     // null = not enough space
    private val newWriter: (dest: SegmentDestination, width: Int, height: Int, rotation: Int) -> SegmentWriter,
    private val onError: (String) -> Unit,
    private val policy: SegmentPolicy = SegmentPolicy(),
    fps: Int = 15,
    private val nowUs: () -> Long = { System.nanoTime() / 1000 }
) {
    private val thinner = FrameThinner(fps)
    private var writer: SegmentWriter? = null       // null between segments; opened on the next frame
    private var segmentStartUs = 0L
    private var segmentName: String? = null

    /** The file being written now and when it started (ms on the [nowUs] clock), or null between files. */
    val currentFile: Pair<String, Long>?
        @Synchronized get() = segmentName?.let { it to segmentStartUs / 1000 }

    @get:Synchronized
    var isRecording = false
        private set

    @Synchronized
    fun start() {
        if (isRecording) return
        thinner.reset()
        isRecording = true
    }

    @Synchronized
    fun stop() {
        isRecording = false
        closeWriter()
    }

    @Synchronized
    fun onFrame(frame: YuvFrame, timestampNs: Long, rotation: Int) {
        if (!isRecording || !thinner.accept(timestampNs)) return
        try {
            val w = writer ?: openWriter(frame, rotation) ?: return
            val pts = nowUs() - segmentStartUs
            w.writeFrame(frame, pts)
            if (policy.shouldRollOver(pts, w.bytesWritten)) closeWriter()   // next frame opens a new file
        } catch (e: Exception) {
            fail(e.message ?: e.toString())
        }
    }

    private fun openWriter(frame: YuvFrame, rotation: Int): SegmentWriter? {
        val dest = nextDestination()
        if (dest == null) {
            fail("storage almost full, stopped")
            return null
        }
        segmentStartUs = nowUs()
        segmentName = dest.name
        return newWriter(dest, frame.width, frame.height, rotation).also { writer = it }
    }

    private fun closeWriter() {
        val w = writer ?: return
        writer = null
        segmentName = null
        try { w.finish() } catch (_: Exception) { /* best effort; the error (if any) is already reported */ }
    }

    private fun fail(message: String) {
        isRecording = false
        closeWriter()
        onError(message)
    }
}
