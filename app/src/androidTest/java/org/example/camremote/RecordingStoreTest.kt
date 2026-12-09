// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.ContentResolver
import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/** Runs ON THE PHONE: saves real recordings through the media library and checks the Gallery sees them. */
@RunWith(AndroidJUnit4::class)
class RecordingStoreTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver: ContentResolver get() = ctx.contentResolver
    private val store by lazy { RecordingStore(ctx) }
    private val names = listOf("rec_t1.mp4", "rec_t2.mp4", "rec_t3.mp4", "rec_t4.mp4", "rec_t5.mp4")

    @Before fun needsAndroid11() { assumeTrue(Build.VERSION.SDK_INT >= 30) }   // the query below is 30+

    @After fun cleanUp() { names.forEach { n -> rows(n).forEach { resolver.delete(it.uri, null, null) } } }

    private class Row(val uri: Uri, val folder: String, val pending: Int)

    /** Media-library entries with this file name, hidden (pending) ones included. */
    private fun rows(name: String): List<Row> {
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.MediaColumns.DISPLAY_NAME}=?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(name))
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
        }
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.IS_PENDING, MediaStore.MediaColumns.VOLUME_NAME
        )
        val out = mutableListOf<Row>()
        resolver.query(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL), cols, args, null)?.use { c ->
            while (c.moveToNext()) {
                val uri = ContentUris.withAppendedId(MediaStore.Video.Media.getContentUri(c.getString(3)), c.getLong(0))
                out += Row(uri, c.getString(1), c.getInt(2))
            }
        }
        return out
    }

    private fun writeGreyFrames(w: Mp4Writer, seconds: Double) {
        val y = ByteBuffer.allocateDirect(640 * 480).apply { while (hasRemaining()) put(128.toByte()); rewind() }
        val uv = ByteBuffer.allocateDirect(640 * 240).apply { while (hasRemaining()) put(128.toByte()); rewind() }
        val f = YuvFrame(640, 480, y, 640, uv, uv, 640, 2)
        val t0 = System.nanoTime() / 1000
        while (System.nanoTime() / 1000 - t0 < seconds * 1_000_000) {
            w.writeFrame(f, System.nanoTime() / 1000 - t0)
            Thread.sleep(66)
        }
    }

    @Test fun segment_appearsInMoviesCamRemote_notPending() {
        val problems = mutableListOf<String>()
        val w = Mp4Writer(store.next(useSd = false, stamp = "t1") { problems += it }, 640, 480, 0, mic = null)
        writeGreyFrames(w, 1.0)
        w.finish()

        assertTrue("problems $problems", problems.isEmpty())
        val r = rows("rec_t1.mp4")
        assertEquals(1, r.size)
        assertEquals("Movies/CamRemote/", r[0].folder)
        assertEquals(0, r[0].pending)
        val ms = resolver.openFileDescriptor(r[0].uri, "r")!!.use { pfd ->
            MediaMetadataRetriever().run {
                setDataSource(pfd.fileDescriptor)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong().also { release() }
            }
        }
        assertTrue("duration $ms ms", ms > 0)
    }

    @Test fun emptySegment_leavesNoEntry() {
        Mp4Writer(store.next(useSd = false, stamp = "t2") {}, 640, 480, 0, mic = null).finish()
        assertTrue(rows("rec_t2.mp4").isEmpty())
    }

    @Test fun cleanupPending_removesLeftovers() {
        MediaStoreDestination(resolver, MediaStore.VOLUME_EXTERNAL_PRIMARY, "rec_t3.mp4").open()   // never finished
        assertEquals(1, rows("rec_t3.mp4").size)
        store.cleanupPending()
        assertTrue(rows("rec_t3.mp4").isEmpty())
    }

    private val library by lazy { MediaStoreRecordingLibrary(ctx) }

    /** Makes a finished ~1 s recording through the real store and returns its library entry. */
    private fun makeRecording(stamp: String): RecordingInfo {
        val w = Mp4Writer(store.next(useSd = false, stamp = stamp) {}, 640, 480, 0, mic = null)
        writeGreyFrames(w, 1.0)
        w.finish()
        return library.list().single { it.name == "rec_$stamp.mp4" }
    }

    @Test fun library_listsFinishedRecording() {
        val r = makeRecording("t4")
        assertTrue("duration ${r.durationMs}", r.durationMs > 0)
        assertTrue("size ${r.sizeBytes}", r.sizeBytes > 0)
        assertTrue("taken ${r.takenMs}", r.takenMs > 0)
    }

    /** The list must show when a recording STARTED (the file's name time), not when it finished. */
    @Test fun library_takenIsStartNotFinish() {
        val startMs = System.currentTimeMillis()
        val w = Mp4Writer(store.next(useSd = false, stamp = "t4") {}, 640, 480, 0, mic = null)
        writeGreyFrames(w, 2.0)
        w.finish()
        val r = library.list().single { it.name == "rec_t4.mp4" }
        assertTrue("taken ${r.takenMs - startMs} ms after start", r.takenMs <= startMs + 500)
    }

    @Test fun library_openGivesSameBytes() {
        val r = makeRecording("t4")
        val expected = resolver.openFileDescriptor(rows("rec_t4.mp4").single().uri, "r")!!.use { pfd ->
            java.io.FileInputStream(pfd.fileDescriptor).use { it.readBytes() }
        }
        library.open(r.id)!!.use { rec ->
            assertEquals(r.sizeBytes, rec.size)
            assertEquals(expected.size.toLong(), rec.size)
            val tail = rec.streamFrom(rec.size - 100).use { it.readBytes() }
            assertArrayEquals(expected.copyOfRange(expected.size - 100, expected.size), tail)
        }
    }

    @Test fun open_rejectsForeignAndPending() {
        MediaStoreDestination(resolver, MediaStore.VOLUME_EXTERNAL_PRIMARY, "rec_t5.mp4").open()   // never finished
        val pendingId = ContentUris.parseId(rows("rec_t5.mp4").single().uri)
        assertTrue(library.list().none { it.name == "rec_t5.mp4" })
        assertNull(library.open(pendingId))
        assertNull(library.open(-1))
    }
}
