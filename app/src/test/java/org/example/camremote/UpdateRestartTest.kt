// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateRestartTest {
    @Test fun cameraLeftOnComesBack() { assertTrue(restartAfterUpdate(true, ResumeState.CAMERA)) }
    @Test fun recordingComesBack() { assertTrue(restartAfterUpdate(true, ResumeState.RECORDING)) }
    @Test fun cameraLeftOffStaysOff() { assertFalse(restartAfterUpdate(true, ResumeState.OFF)) }
    @Test fun viewerPhoneNeverStartsCamera() {
        ResumeState.values().forEach { assertFalse(it.name, restartAfterUpdate(false, it)) }
    }
}
