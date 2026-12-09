// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * Back to the direct road at home (docs/superpowers/specs/2026-12-01-back-to-direct-design.md).
 *
 * After a camera hiccup at home the viewer brings the away tunnel up (the Wi-Fi might only look like home).
 * While that tunnel is up the phone can't try the direct way, so it listens for the camera's own announcement
 * on the Wi-Fi instead. Hearing the saved camera at exactly its saved address means: take the tunnel down and
 * go direct again. An announcement carries no trust — the direct connection still checks the pinned
 * fingerprint — so a fake one only costs one failed try; if the direct way fails soon after a switch, this
 * ignores announcements for a while so the phone doesn't flip back and forth.
 * Called from the screen's thread and from NSD answers, hence @Synchronized.
 */
class BackToDirect(private val coolDownMs: Long = 300_000, private val failWindowMs: Long = 20_000) {
    private var lastSwitch: Long? = null
    private var coolUntil = Long.MIN_VALUE

    @Synchronized fun shouldListen(tunnelUp: Boolean, onLookalike: Boolean, nowMs: Long): Boolean =
        tunnelUp && onLookalike && nowMs >= coolUntil

    /** True = take the tunnel down now ([found] and [savedHost] are "ip:port"). */
    @Synchronized fun heard(found: String, savedHost: String, tunnelUp: Boolean, onLookalike: Boolean, nowMs: Long): Boolean {
        if (found != savedHost || !shouldListen(tunnelUp, onLookalike, nowMs)) return false
        lastSwitch = nowMs
        return true
    }

    /** A request that started at [startedAtMs] got no answer. One started before the switch (still waiting on the
     *  tunnel) says nothing about the direct way, so it's ignored. */
    @Synchronized fun directFailed(startedAtMs: Long, nowMs: Long) {
        val s = lastSwitch ?: return
        if (startedAtMs < s) return
        if (nowMs - s <= failWindowMs) coolUntil = nowMs + coolDownMs
        lastSwitch = null
    }
}
