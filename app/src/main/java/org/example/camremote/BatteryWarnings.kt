// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** Which low-battery notification the viewer should show about the camera. */
enum class BatteryWarning { NONE, LOW, VERY_LOW }

/** Which warnings were already shown during this discharge (each comes only once). */
data class BatteryWarnState(val warnedLow: Boolean = false, val warnedVeryLow: Boolean = false)

private const val LOW = 20
private const val VERY_LOW = 10
private const val REARM_ABOVE = 25   // not 20: a jumpy gauge (20 -> 21 -> 20) must not repeat the warning

/**
 * Decides the warning for one battery reading. Never warns while charging; charging or a level
 * above [REARM_ABOVE] makes both warnings ready again. An unknown level (< 0) changes nothing.
 */
fun decideBatteryWarning(level: Int, charging: Boolean, state: BatteryWarnState): Pair<BatteryWarning, BatteryWarnState> = when {
    level < 0 -> BatteryWarning.NONE to state
    charging || level > REARM_ABOVE -> BatteryWarning.NONE to BatteryWarnState()
    level <= VERY_LOW && !state.warnedVeryLow -> BatteryWarning.VERY_LOW to BatteryWarnState(warnedLow = true, warnedVeryLow = true)
    level <= LOW && !state.warnedLow -> BatteryWarning.LOW to state.copy(warnedLow = true)
    else -> BatteryWarning.NONE to state
}

/** The notification's words; empty for [BatteryWarning.NONE]. */
fun batteryWarningText(warning: BatteryWarning, level: Int): String = when (warning) {
    BatteryWarning.NONE -> ""
    BatteryWarning.LOW -> "Camera battery is low: $level%. Plug it in soon."
    BatteryWarning.VERY_LOW -> "Camera battery is very low: $level%. It will turn off soon."
}

/** The Remote screen's battery line; null when the camera doesn't say (older camera, or level unknown). */
fun batteryStatusLine(level: Int?, charging: Boolean?): String? =
    if (level == null || level < 0) null
    else "Battery: $level%, ${if (charging == true) "charging" else "not charging"}"
