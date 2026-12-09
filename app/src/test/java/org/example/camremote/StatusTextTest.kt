// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StatusTextTest {

    @Test fun cameraModeText_all() {
        assertEquals("camera asleep", cameraModeText(CameraMode.OFF))
        assertEquals("camera watching", cameraModeText(CameraMode.WATCHING))
        assertEquals("camera on", cameraModeText(CameraMode.ON))
    }

    @Test fun watchingNote() {
        assertEquals("Ready · Watching for motion", notificationText(false, 0, false, 0, watching = true))
        assertEquals("Recording 0:00:05", notificationText(true, 5, false, 0, watching = true))   // recording wins
    }

    @Test fun motionRecording() {
        assertEquals("Recording 0:00:05 · Motion", notificationText(true, 5, false, 0, motion = true))
    }

    @Test fun motionStatus_watching() { assertEquals(listOf("Watching for motion"), motionStatusLines(true, false, false)) }
    @Test fun motionStatus_clip() { assertEquals(listOf("Motion recording"), motionStatusLines(true, true, false)) }
    @Test fun motionStatus_tooDark() {
        assertEquals(listOf("Watching for motion", "Too dark to watch for motion"), motionStatusLines(true, false, true))
    }
    // An older camera doesn't send these fields: nothing to say.
    @Test fun motionStatus_missingFields_isEmpty() { assertEquals(emptyList<String>(), motionStatusLines(null, null, null)) }

    @Test fun ready() { assertEquals("Ready", notificationText(false, 0, false, 0)) }

    @Test fun recordingTalkingListening() {
        assertEquals("Recording 0:12:34 · Talking… · Someone is listening", notificationText(true, 754, true, 2))
    }

    @Test fun listeningOnly() { assertEquals("Ready · Someone is listening", notificationText(false, 0, false, 1)) }

    @Test fun clearsOnlyPrivateFolderNote() {
        assertNull(clearedError("saving to private folder (no volume)"))
        assertEquals("camera: x", clearedError("camera: x"))
        assertNull(clearedError(null))
    }

    @Test fun playingSound_notTalking() {
        assertEquals("Ready · Playing chime…", notificationText(false, 0, false, 0, sound = "chime"))
        assertEquals("Recording 0:00:05 · Playing beep… · Someone is listening", notificationText(true, 5, false, 1, sound = "beep"))
    }

    // The "RECORDING h:mm:ss" words are shown in red; only that first line.
    @Test fun recordingLine_whileRecording() {
        assertEquals(17, recordingLineEnd("RECORDING 0:00:05\nFree space: 900 MB"))
        assertEquals(17, recordingLineEnd("RECORDING 0:00:05"))
    }
    @Test fun recordingLine_notWhenIdleOrUnknown() {
        assertNull(recordingLineEnd("Idle\nFree space: 900 MB"))
        assertNull(recordingLineEnd("Camera not answering"))
        assertNull(recordingLineEnd("Connecting…"))
    }
}
