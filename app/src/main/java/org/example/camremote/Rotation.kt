// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * How far the picture must be turned clockwise to look upright: the camera's own rotation (which
 * assumes the phone stands upright) plus the user's "Rotate picture" quarter turns, for phones
 * mounted on their side or lying flat.
 */
fun effectiveRotation(sensorDegrees: Int, quarterTurns: Int): Int = ((sensorDegrees + 90 * quarterTurns) % 360 + 360) % 360

/** How the web server reads and changes the "Rotate picture" setting (0..3 quarter turns). */
interface RotationEndpoint {
    fun current(): Int
    fun save(turns: Int)
}
