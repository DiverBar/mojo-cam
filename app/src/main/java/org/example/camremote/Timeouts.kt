// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** How long the viewer waits for the camera: to connect, and between bytes of an answer. */
data class Timeouts(val connectMs: Int, val readMs: Int)

/**
 * Home Wi-Fi: notice a missing camera fast. Away (mobile data, or through the VPN home): the long way
 * round needs more time, especially the first packet while the tunnel wakes up.
 */
fun linkTimeouts(away: Boolean): Timeouts = if (away) Timeouts(8_000, 10_000) else Timeouts(2_500, 4_000)

/**
 * A guest's phone joining (claiming its invite): done once, so it may wait. An old phone on slow Wi-Fi took longer
 * than the home limits to set up the secure connection (Galaxy S3, 2026-11-30), and gave up before the camera answered.
 */
val JOIN_TIMEOUTS = Timeouts(10_000, 15_000)
