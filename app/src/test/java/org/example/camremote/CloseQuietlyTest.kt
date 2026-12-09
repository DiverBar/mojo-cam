// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Android 7 (Galaxy S3, 2026-11-30) stops the app when a secure connection is closed on the screen's thread: closing
 * it sends a goodbye over the network. Leaving the Remote screen closed the live picture there and crashed.
 */
class CloseQuietlyTest {
    private class Fake : HttpURLConnection(URL("https://127.0.0.1/")) {
        @Volatile var closedOn: Thread? = null
        val closed = CountDownLatch(1)
        override fun disconnect() { closedOn = Thread.currentThread(); closed.countDown() }
        override fun usingProxy() = false
        override fun connect() {}
    }

    @Test fun closesOffTheCallersThread() {
        val c = Fake()
        disconnectInBackground(c)
        assertTrue(c.closed.await(2, TimeUnit.SECONDS))
        assertNotNull(c.closedOn)
        assertNotEquals(Thread.currentThread(), c.closedOn)
    }

    @Test fun nothingToClose() { disconnectInBackground(null) }   // no connection yet: nothing happens, no crash

    @Test fun aFailingCloseIsIgnored() {
        val c = object : HttpURLConnection(URL("https://127.0.0.1/")) {
            val done = CountDownLatch(1)
            override fun disconnect() { done.countDown(); throw IllegalStateException("socket already gone") }
            override fun usingProxy() = false
            override fun connect() {}
        }
        disconnectInBackground(c)
        assertTrue(c.done.await(2, TimeUnit.SECONDS))   // the background thread swallowed it (the test would crash otherwise)
    }
}
