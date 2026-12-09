// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Test

class RotationTest {
    @Test fun noTurns_keepsCameraRotation() { assertEquals(90, effectiveRotation(90, 0)) }
    @Test fun oneTurn_addsQuarter() { assertEquals(180, effectiveRotation(90, 1)) }
    @Test fun wrapsPastFullCircle() { assertEquals(0, effectiveRotation(90, 3)) }
    @Test fun twoTurns_from270() { assertEquals(90, effectiveRotation(270, 2)) }
}
