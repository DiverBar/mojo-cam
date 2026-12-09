// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.File

// ---- rules (no Android here, so they're unit-tested on the laptop) -----------------------------

/** Folder inside Movies where recordings go, so the Gallery shows them as one "CamRemote" album. */
const val RECORDINGS_FOLDER = "CamRemote"

/** Where a recording is saved. */
enum class SaveRoute {
    MEDIA_STORE,     // Android 10+: through the media library into Movies/CamRemote
    PUBLIC_FOLDER,   // Android 7–9: straight into Movies/CamRemote (needs the storage permission)
    PRIVATE_FOLDER   // the app's own folder: hidden from the Gallery, but always works
}

/**
 * Picks where recordings go. Android 7–9 can't write to an SD card's public folders, and needs the
 * storage permission ([canWriteShared]) for the phone's own Movies folder.
 */
fun chooseRoute(sdk: Int, useSd: Boolean, canWriteShared: Boolean): SaveRoute = when {
    sdk >= 29 -> SaveRoute.MEDIA_STORE
    useSd -> SaveRoute.PRIVATE_FOLDER
    canWriteShared -> SaveRoute.PUBLIC_FOLDER
    else -> SaveRoute.PRIVATE_FOLDER
}

/** "rec_<stamp>.mp4", or with _1, _2… when that name is [taken] (Stop → Start within one second). */
fun segmentName(stamp: String, taken: (String) -> Boolean): String {
    var name = "rec_$stamp.mp4"
    var n = 1
    while (taken(name)) name = "rec_${stamp}_${n++}.mp4"
    return name
}

/**
 * Uses the [shared] destination if there is one and it can be created; otherwise falls back to
 * [private] so recording never stops just because the Gallery folder isn't available, and
 * [report]s why.
 */
fun pickDestination(
    shared: (() -> SegmentDestination)?,
    private: () -> SegmentDestination,
    report: (String) -> Unit
): SegmentDestination {
    if (shared == null) return private()
    return try {
        shared()
    } catch (e: Exception) {
        report("saving to private folder (${e.message})")
        private()
    }
}

// ---- Android side ------------------------------------------------------------------------------

/** "Movies/CamRemote/" — how the media library writes the folder (with the trailing slash). */
private val RELATIVE_FOLDER = "${Environment.DIRECTORY_MOVIES}/$RECORDINGS_FOLDER/"

/**
 * One recording saved through the media library (Android 10+). It's created hidden ("pending"),
 * so the Gallery never shows a half-written video; [publish] un-hides it, [discard] deletes it.
 */
@RequiresApi(29)
class MediaStoreDestination(
    private val resolver: ContentResolver,
    volume: String,
    override val name: String
) : SegmentDestination {
    private val uri: Uri = resolver.insert(
        MediaStore.Video.Media.getContentUri(volume),
        ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, RELATIVE_FOLDER)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
    ) ?: throw IllegalStateException("media library refused $name")
    private var pfd: ParcelFileDescriptor? = null

    /** Opens the entry for writing (once; later calls give the same open file). */
    override fun open(): MuxerTarget {
        val p = pfd ?: (resolver.openFileDescriptor(uri, "rw") ?: throw IllegalStateException("can't open $name"))
        pfd = p
        return MuxerTarget.Fd(p.fileDescriptor)
    }

    override fun publish() {
        closeFile()
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    }

    override fun discard() {
        closeFile()
        resolver.delete(uri, null, null)
    }

    private fun closeFile() {
        try { pfd?.close() } catch (_: Exception) {}
        pfd = null
    }
}

/** Decides and creates where each recording goes; see [chooseRoute]. */
class RecordingStore(private val ctx: Context) {
    private val resolver: ContentResolver get() = ctx.contentResolver

    /** Where the next recording goes. Never fails: falls back to the private folder and [onProblem]s why. */
    fun next(useSd: Boolean, stamp: String, onProblem: (String) -> Unit): SegmentDestination {
        val sdk = Build.VERSION.SDK_INT
        val canWriteShared = sdk >= 29 || ContextCompat.checkSelfPermission(
            ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        val shared: (() -> SegmentDestination)? = when (chooseRoute(sdk, useSd, canWriteShared)) {
            SaveRoute.MEDIA_STORE -> { { mediaStoreDestination(useSd, stamp) } }
            SaveRoute.PUBLIC_FOLDER -> { { publicFolderDestination(stamp) } }
            SaveRoute.PRIVATE_FOLDER -> null
        }
        return pickDestination(shared, { privateDestination(useSd, stamp) }, onProblem)
    }

    /** Deletes this app's hidden, never-finished recordings (left behind if the app was killed mid-recording). */
    fun cleanupPending() {
        if (Build.VERSION.SDK_INT < 29) return
        for (volume in MediaStore.getExternalVolumeNames(ctx)) {
            val collection = MediaStore.Video.Media.getContentUri(volume)
            queryIncludingPending(
                collection,
                "${MediaStore.MediaColumns.IS_PENDING}=1 AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(RELATIVE_FOLDER)
            )?.use { c ->
                while (c.moveToNext()) {
                    try { resolver.delete(ContentUris.withAppendedId(collection, c.getLong(0)), null, null) } catch (_: Exception) {}
                }
            }
        }
    }

    @RequiresApi(29)
    private fun mediaStoreDestination(useSd: Boolean, stamp: String): SegmentDestination {
        val volume = if (useSd) {
            MediaStore.getExternalVolumeNames(ctx).firstOrNull { it != MediaStore.VOLUME_EXTERNAL_PRIMARY }
                ?: MediaStore.VOLUME_EXTERNAL_PRIMARY
        } else MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collection = MediaStore.Video.Media.getContentUri(volume)
        val name = segmentName(stamp) { candidate ->
            queryIncludingPending(
                collection,
                "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND ${MediaStore.MediaColumns.RELATIVE_PATH}=?",
                arrayOf(candidate, RELATIVE_FOLDER)
            )?.use { it.count > 0 } ?: false
        }
        // Open it now, so a problem shows up here (and we fall back) rather than mid-recording.
        return MediaStoreDestination(resolver, volume, name).also { it.open() }
    }

    @Suppress("DEPRECATION")   // the only way on Android 7–9
    private fun publicFolderDestination(stamp: String): SegmentDestination {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), RECORDINGS_FOLDER)
        if (!dir.isDirectory && !dir.mkdirs()) throw IllegalStateException("can't create ${dir.path}")
        val file = File(dir, segmentName(stamp) { File(dir, it).exists() })
        return FileDestination(file) { f ->
            MediaScannerConnection.scanFile(ctx, arrayOf(f.path), arrayOf("video/mp4"), null)   // tell the Gallery
        }
    }

    private fun privateDestination(useSd: Boolean, stamp: String): SegmentDestination {
        val dir = Storage.dir(ctx, useSd)
        return FileDestination(File(dir, segmentName(stamp) { File(dir, it).exists() }))
    }

    /** Only this app's own entries are visible (no read permission), which is what we want. */
    @RequiresApi(29)
    private fun queryIncludingPending(collection: Uri, selection: String, args: Array<String>): Cursor? {
        val cols = arrayOf(MediaStore.MediaColumns._ID)
        return if (Build.VERSION.SDK_INT >= 30) {
            resolver.query(collection, cols, Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
                putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            }, null)
        } else {
            @Suppress("DEPRECATION")
            resolver.query(MediaStore.setIncludePending(collection), cols, selection, args, null)
        }
    }
}

/**
 * The camera's own finished recordings in Movies/CamRemote, read from the media library.
 * Without any read permission Android only shows this app's own entries — exactly what we want.
 */
class MediaStoreRecordingLibrary(private val ctx: Context) : RecordingLibrary {
    private val resolver: ContentResolver get() = ctx.contentResolver

    private val collection: Uri =
        if (Build.VERSION.SDK_INT >= 29) MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        else MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    @Suppress("DEPRECATION")   // DATA is the only way to match the folder on Android 7–9
    private val folderSelection: Pair<String, String> =
        if (Build.VERSION.SDK_INT >= 29) "${MediaStore.MediaColumns.RELATIVE_PATH}=?" to RELATIVE_FOLDER
        else "${MediaStore.MediaColumns.DATA} LIKE ?" to "%/${Environment.DIRECTORY_MOVIES}/$RECORDINGS_FOLDER/%"

    override fun list(): List<RecordingInfo> = query(null)

    override fun open(id: Long): OpenedRecording? {
        if (query(id).isEmpty()) return null                     // not one of our finished recordings
        val pfd = resolver.openFileDescriptor(ContentUris.withAppendedId(collection, id), "r") ?: return null
        return object : OpenedRecording {
            override val size: Long = pfd.statSize
            override fun streamFrom(offset: Long): java.io.InputStream =
                ParcelFileDescriptor.AutoCloseInputStream(pfd).also { it.channel.position(offset) }
            override fun close() { try { pfd.close() } catch (_: Exception) {} }
        }
    }

    /** Finished recordings in our folder, newest first; only the one with [id] if given. */
    private fun query(id: Long?): List<RecordingInfo> {
        val (folderClause, folderArg) = folderSelection
        val selection = if (id == null) folderClause else "$folderClause AND ${MediaStore.MediaColumns._ID}=?"
        val args = if (id == null) arrayOf(folderArg) else arrayOf(folderArg, id.toString())
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED, MediaStore.Video.VideoColumns.DURATION, MediaStore.MediaColumns.SIZE
        )
        val out = mutableListOf<RecordingInfo>()
        // Pending (still being written) entries aren't returned by a normal query.
        resolver.query(collection, cols, selection, args, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
            while (c.moveToNext()) {
                // DATE_ADDED = when the entry was created = when this recording started.
                // (DATE_TAKEN is filled in when the file is finished, so it would show the end time.)
                out += RecordingInfo(c.getLong(0), c.getString(1) ?: "", c.getLong(2) * 1000, c.getLong(3), c.getLong(4))
            }
        }
        return out
    }
}
