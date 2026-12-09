// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Test

class PowerWarningsTest {
    private val fresh = PowerWarnState()

    // ---- unplugged ----

    @Test fun firstReading_unplugged_noWarning() =   // just installed: we don't know it was ever plugged in
        assertEquals(emptyList<PowerWarning>() to PowerWarnState(false, false), decidePowerWarnings(false, 25.0, fresh))

    @Test fun pluggedThenUnplugged_warns() =
        assertEquals(listOf(PowerWarning.UNPLUGGED), decidePowerWarnings(false, 25.0, PowerWarnState(true)).first)

    @Test fun unplugged_onlyOnce() {
        val s = decidePowerWarnings(false, 25.0, PowerWarnState(true)).second
        assertEquals(emptyList<PowerWarning>(), decidePowerWarnings(false, 25.0, s).first)
    }

    @Test fun replugged_thenUnpluggedAgain_warnsAgain() {
        var s = decidePowerWarnings(false, 25.0, PowerWarnState(true)).second
        s = decidePowerWarnings(true, 25.0, s).second
        assertEquals(listOf(PowerWarning.UNPLUGGED), decidePowerWarnings(false, 25.0, s).first)
    }

    @Test fun alwaysOnBattery_neverWarns() {   // birdhouse use: low-battery warnings cover it
        var s = fresh
        repeat(5) { val (w, n) = decidePowerWarnings(false, 25.0, s); assertEquals(emptyList<PowerWarning>(), w); s = n }
    }

    @Test fun olderCamera_unknownPlug_keepsMemory() =
        assertEquals(PowerWarnState(true, false), decidePowerWarnings(null, null, PowerWarnState(true)).second)

    // ---- hot ----

    @Test fun at45_hot() =
        assertEquals(listOf(PowerWarning.HOT) to PowerWarnState(true, true), decidePowerWarnings(true, 45.0, PowerWarnState(true)))

    @Test fun at44_notHot() = assertEquals(emptyList<PowerWarning>(), decidePowerWarnings(true, 44.9, fresh).first)

    @Test fun hot_onlyOnce() = assertEquals(emptyList<PowerWarning>(), decidePowerWarnings(true, 47.0, PowerWarnState(true, true)).first)

    @Test fun wobble_noRepeat() {   // 45 -> 42 -> 45: still the same hot spell
        val s = decidePowerWarnings(true, 42.0, PowerWarnState(true, true)).second
        assertEquals(emptyList<PowerWarning>(), decidePowerWarnings(true, 45.0, s).first)
    }

    @Test fun cooledBelow40_rearms() {
        val s = decidePowerWarnings(true, 39.0, PowerWarnState(true, true)).second
        assertEquals(listOf(PowerWarning.HOT), decidePowerWarnings(true, 46.0, s).first)
    }

    @Test fun unknownTemp_changesNothing() {
        assertEquals(PowerWarnState(true, true), decidePowerWarnings(true, 0.0, PowerWarnState(true, true)).second)
        assertEquals(PowerWarnState(true, true), decidePowerWarnings(true, null, PowerWarnState(true, true)).second)
    }

    @Test fun unpluggedAndHot_both() =
        assertEquals(listOf(PowerWarning.UNPLUGGED, PowerWarning.HOT), decidePowerWarnings(false, 48.0, PowerWarnState(true)).first)

    // ---- words ----

    @Test fun texts() {
        assertEquals("Camera is unplugged (battery 54%). Check the charger and cable.", powerWarningText(PowerWarning.UNPLUGGED, 54, 25.0))
        assertEquals("Camera is unplugged. Check the charger and cable.", powerWarningText(PowerWarning.UNPLUGGED, -1, null))
        assertEquals(
            "Camera phone is hot: 46°C. It may stop charging. Give it some air and close live view for a while.",
            powerWarningText(PowerWarning.HOT, 80, 46.3)
        )
        assertEquals(
            "Camera phone is hot. It may stop charging. Give it some air and close live view for a while.",
            powerWarningText(PowerWarning.HOT, 80, null)
        )
    }
}
