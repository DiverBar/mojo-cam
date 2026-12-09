// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.io.File
import java.io.FileDescriptor

/** Where the MP4 muxer writes: a file path, or an already-open file (e.g. from the media library). */
sealed class MuxerTarget {
    class Path(val path: String) : MuxerTarget()
    class Fd(val fd: FileDescriptor) : MuxerTarget()
}

/**
 * Where one recording file goes. The writer [open]s it, writes, and then either [publish]es it
 * (finished with real content — make it visible) or [discard]s it (empty or failed — remove it).
 */
interface SegmentDestination {
    /** File name, e.g. "rec_20261121_101500.mp4". */
    val name: String
    fun open(): MuxerTarget
    fun publish()
    fun discard()
}

/** A plain file on disk. [onPublished] runs once the file is finished (e.g. to tell the media scanner). */
class FileDestination(val file: File, private val onPublished: (File) -> Unit = {}) : SegmentDestination {
    override val name: String get() = file.name
    override fun open(): MuxerTarget = MuxerTarget.Path(file.path)
    override fun publish() = onPublished(file)
    override fun discard() { file.delete() }
}
