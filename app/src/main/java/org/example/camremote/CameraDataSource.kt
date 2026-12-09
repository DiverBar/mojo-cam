// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection

/**
 * Feeds the video player from the camera over the paired (pinned, keyed) connection, fetching only
 * the parts being watched. The player's address is camremote://recording/<id> — the key never
 * appears in it.
 */
@OptIn(UnstableApi::class)
class CameraDataSource(private val link: CameraLink) : BaseDataSource(true) {
    private var conn: HttpURLConnection? = null
    private var input: InputStream? = null
    private var uri: Uri? = null
    private var left = UNSET   // bytes still to read, or UNSET when the camera didn't say

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        val id = dataSpec.uri.lastPathSegment?.toLongOrNull() ?: throw IOException("Bad recording address")
        val c = link.open("recording/$id")
        rangeHeader(dataSpec.position, dataSpec.length)?.let { c.setRequestProperty("Range", it) }
        val code = c.responseCode
        if (code != 200 && code != 206) {
            c.disconnect()
            throw HttpDataSource.InvalidResponseCodeException(code, null, null, emptyMap(), dataSpec, ByteArray(0))
        }
        conn = c
        val stream = c.inputStream
        input = stream
        val size = c.contentLengthLong   // -1 when not sent
        if (code == 200 && dataSpec.position > 0) {   // range ignored: skip to where the player asked
            var skip = dataSpec.position
            while (skip > 0) {
                val n = stream.skip(skip)
                if (n <= 0) { if (stream.read() < 0) throw IOException("Recording ended early") else skip-- } else skip -= n
            }
        }
        val remaining = when {
            size < 0 -> UNSET
            code == 200 -> size - dataSpec.position
            else -> size
        }
        left = if (dataSpec.length != C.LENGTH_UNSET.toLong()) dataSpec.length else remaining
        transferStarted(dataSpec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left == 0L) return C.RESULT_END_OF_INPUT
        val want = if (left == UNSET) length else minOf(length.toLong(), left).toInt()
        val n = input?.read(buffer, offset, want) ?: return C.RESULT_END_OF_INPUT
        if (n < 0) return C.RESULT_END_OF_INPUT
        if (left != UNSET) left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        val wasOpen = conn != null
        try { input?.close() } catch (_: IOException) { }
        conn?.disconnect()
        input = null; conn = null; uri = null
        if (wasOpen) transferEnded()
    }
}
