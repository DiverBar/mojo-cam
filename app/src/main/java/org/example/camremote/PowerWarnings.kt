// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** Warnings about the camera's power beyond a low battery (see BatteryWarnings.kt). */
enum class PowerWarning { UNPLUGGED, HOT }

/**
 * What the viewer remembers between checks: whether the camera was plugged in last time
 * (null = not known yet) and whether the "hot" warning was already shown.
 */
data class PowerWarnState(val lastPlugged: Boolean? = null, val warnedHot: Boolean = false)

const val HOT_AT_C = 45.0       // the S6 stops charging at 50 °C: warn before that
const val COOL_BELOW_C = 40.0   // not 45: a reading wobbling 45 -> 44 -> 45 must not repeat the warning

/**
 * Decides the power warnings for one camera reading.
 * - UNPLUGGED only when the camera was seen plugged in last time and isn't now (once per unplug;
 *   a camera that has always run on battery never gets it — the low-battery warnings cover that).
 * - HOT once when the camera reaches [HOT_AT_C]; ready again once it's below [COOL_BELOW_C].
 * Unknown values (null, or a temperature of 0 or less) change nothing.
 */
fun decidePowerWarnings(plugged: Boolean?, tempC: Double?, state: PowerWarnState): Pair<List<PowerWarning>, PowerWarnState> {
    val warnings = mutableListOf<PowerWarning>()
    if (plugged == false && state.lastPlugged == true) warnings += PowerWarning.UNPLUGGED
    var warnedHot = state.warnedHot
    if (tempC != null && tempC > 0) {
        if (tempC >= HOT_AT_C && !warnedHot) { warnings += PowerWarning.HOT; warnedHot = true }
        else if (tempC < COOL_BELOW_C) warnedHot = false
    }
    return warnings to PowerWarnState(plugged ?: state.lastPlugged, warnedHot)
}

/** The notification's words. [level] or [tempC] may be unknown. */
fun powerWarningText(warning: PowerWarning, level: Int?, tempC: Double?): String = when (warning) {
    PowerWarning.UNPLUGGED ->
        "Camera is unplugged" + (if (level != null && level >= 0) " (battery $level%)" else "") +
            ". Check the charger and cable."
    PowerWarning.HOT ->
        "Camera phone is hot" + (if (tempC != null && tempC > 0) ": ${tempC.toInt()}°C" else "") +
            ". It may stop charging. Give it some air and close live view for a while."
}
