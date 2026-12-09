// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.os.Environment
import androidx.core.content.ContextCompat
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

object Storage {
    // Index 0 is primary storage, index 1 (if present and mounted) is the removable SD card.
    // These app-specific folders are writable without any permission or SAF picker (API 19+).
    private fun dirs(ctx: Context): Array<File?> =
        ContextCompat.getExternalFilesDirs(ctx, Environment.DIRECTORY_MOVIES)

    fun hasSd(ctx: Context): Boolean = dirs(ctx).let { it.size > 1 && it[1] != null }

    fun dir(ctx: Context, useSd: Boolean): File {
        val d = dirs(ctx)
        val target = if (useSd && d.size > 1 && d[1] != null) d[1]!! else (d.getOrNull(0) ?: ctx.filesDir)
        target.mkdirs()
        return target
    }

    fun freeMb(dir: File): Long = dir.usableSpace / (1024 * 1024)

    /** Local IPv4 address, preferring Wi-Fi / hotspot interfaces. */
    fun localIp(): String? {
        val found = mutableListOf<Pair<String, String>>()
        val ifs = NetworkInterface.getNetworkInterfaces()?.toList() ?: emptyList()
        for (ni in ifs) {
            if (!ni.isUp || ni.isLoopback) continue
            for (a in ni.inetAddresses) {
                if (a is Inet4Address && !a.isLoopbackAddress) found += ni.name to a.hostAddress.orEmpty()
            }
        }
        return found.firstOrNull { it.first.startsWith("wlan") || it.first.startsWith("ap") }?.second
            ?: found.firstOrNull()?.second
    }
}
