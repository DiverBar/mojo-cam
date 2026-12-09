// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.net.HttpURLConnection
import kotlin.concurrent.thread

/**
 * Closes [c] on a short-lived background thread. Android 7's secure connections send a goodbye over the network when
 * closed, and Android stops an app that does network work on the screen's thread (seen on a Galaxy S3, 2026-11-30:
 * leaving the Remote screen closed the live picture there and crashed). Newer Android doesn't, so it went unnoticed.
 * Any error while closing is ignored: the connection is being thrown away anyway.
 */
fun disconnectInBackground(c: HttpURLConnection?) {
    if (c == null) return
    thread(name = "close-connection", isDaemon = true) {
        try { c.disconnect() } catch (_: Throwable) { }
    }
}
