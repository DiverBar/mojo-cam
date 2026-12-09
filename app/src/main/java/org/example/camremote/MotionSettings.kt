// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.util.Locale

/** A marked rectangle on the upright picture (as the viewer sees it), each value 0..1. */
data class MotionArea(val x: Float, val y: Float, val w: Float, val h: Float)

/** How big a change counts as motion. */
enum class Sensitivity {
    LOW, MEDIUM, HIGH;

    companion object {
        fun parse(s: String?): Sensitivity? = values().firstOrNull { it.name.lowercase() == s }
    }
}

const val MAX_AREAS = 4
const val MIN_AREA_SIZE = 0.05f

/**
 * Reads "x,y,w,h;x,y,w,h" (empty or null = no areas = the whole picture).
 * Null when anything is wrong: too many areas, not numbers, outside the picture, or too small.
 */
fun parseAreas(s: String?): List<MotionArea>? {
    if (s.isNullOrBlank()) return emptyList()
    val parts = s.split(";")
    if (parts.size > MAX_AREAS) return null
    return parts.map { part ->
        val n = part.split(",").map { it.trim().toFloatOrNull() ?: return null }
        if (n.size != 4) return null
        val (x, y, w, h) = n
        if (x < 0f || y < 0f || w < MIN_AREA_SIZE || h < MIN_AREA_SIZE) return null
        if (x + w > 1.0001f || y + h > 1.0001f) return null
        MotionArea(x, y, w, h)
    }
}

/** The text form [parseAreas] reads back, 3 decimals per value. */
fun formatAreas(a: List<MotionArea>): String =
    a.joinToString(";") { r -> listOf(r.x, r.y, r.w, r.h).joinToString(",") { String.format(Locale.US, "%.3f", it) } }

/** How the web server reads and changes the camera phone's motion settings. */
interface MotionEndpoint {
    fun current(): Triple<IdleSetting, Sensitivity, List<MotionArea>>
    fun save(idle: IdleSetting, sensitivity: Sensitivity, areas: List<MotionArea>)
}
