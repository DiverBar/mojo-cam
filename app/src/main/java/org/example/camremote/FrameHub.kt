// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** One encoded camera picture. [seq] counts up from 1 so viewers can tell new frames from old. */
class Frame(val seq: Long, val jpeg: ByteArray, val rotation: Int)

/**
 * Holds the newest camera picture for live view.
 *
 * Viewers call [touch] whenever they ask for a picture; the camera only spends effort encoding
 * frames while [wanted] is true, i.e. someone asked within the last [activeWindowMs].
 * Written from the camera's analyzer thread, read from the web server's threads.
 */
class FrameHub(
    private val clock: () -> Long = System::currentTimeMillis,
    private val activeWindowMs: Long = 3000
) {
    private val lock = Object()
    private var lastTouch: Long? = null
    private var newest: Frame? = null

    fun touch() = synchronized(lock) { lastTouch = clock() }

    fun wanted(): Boolean = synchronized(lock) {
        val t = lastTouch ?: return false
        clock() - t <= activeWindowMs
    }

    fun publish(jpeg: ByteArray, rotation: Int) = synchronized(lock) {
        newest = Frame((newest?.seq ?: 0L) + 1, jpeg, rotation)
        lock.notifyAll()   // wake any live streams waiting in awaitNewer
    }

    fun latest(): Frame? = synchronized(lock) { newest }

    /**
     * A frame newer than [afterSeq]: straight away if there already is one, otherwise waits up to
     * [timeoutMs] for the camera to publish one. Null if nothing new arrived in time.
     */
    fun awaitNewer(afterSeq: Long, timeoutMs: Long): Frame? {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000
        synchronized(lock) {
            while (true) {
                newest?.let { if (it.seq > afterSeq) return it }
                val leftMs = (deadline - System.nanoTime()) / 1_000_000
                if (leftMs <= 0) return null
                lock.wait(leftMs)
            }
        }
    }
}
