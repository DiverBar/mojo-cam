// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.example.camremote.AutoEvent.CAMERA_STARTED
import org.example.camremote.AutoEvent.CAMERA_STOPPED
import org.example.camremote.AutoEvent.RECORDING_FAILED
import org.example.camremote.AutoEvent.RECORDING_STARTED
import org.example.camremote.AutoEvent.RECORDING_STOPPED
import org.example.camremote.ResumeState.CAMERA
import org.example.camremote.ResumeState.OFF
import org.example.camremote.ResumeState.RECORDING
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoStartTest {

    @Test fun cameraStarted_fromOff_isCamera() { assertEquals(CAMERA, nextResumeState(OFF, CAMERA_STARTED)) }
    // Pressing Start means "camera on"; an old "recording" note must not make a later reboot record.
    @Test fun cameraStarted_fromRecording_isCamera() { assertEquals(CAMERA, nextResumeState(RECORDING, CAMERA_STARTED)) }
    @Test fun recordingStarted_isRecording() { assertEquals(RECORDING, nextResumeState(CAMERA, RECORDING_STARTED)) }
    @Test fun recordingStopped_isCamera() { assertEquals(CAMERA, nextResumeState(RECORDING, RECORDING_STOPPED)) }
    @Test fun recordingFailed_dropsToCamera() { assertEquals(CAMERA, nextResumeState(RECORDING, RECORDING_FAILED)) }
    @Test fun cameraStopped_fromRecording_isOff() { assertEquals(OFF, nextResumeState(RECORDING, CAMERA_STOPPED)) }
    @Test fun recordingStopped_whenOff_staysOff() { assertEquals(OFF, nextResumeState(OFF, RECORDING_STOPPED)) }

    @Test fun parse_roundTrip() { ResumeState.values().forEach { assertEquals(it, ResumeState.parse(it.name.lowercase())) } }
    @Test fun parse_unknown_isOff() { assertEquals(OFF, ResumeState.parse(null)); assertEquals(OFF, ResumeState.parse("banana")) }

    @Test fun home_off_doesNothing() { assertEquals(HomeAction.NOTHING, homeAction(OFF, false)) }
    @Test fun home_camera_startsCamera() { assertEquals(HomeAction.START_CAMERA, homeAction(CAMERA, false)) }
    @Test fun home_recording_startsRecording() { assertEquals(HomeAction.START_RECORDING, homeAction(RECORDING, false)) }
    @Test fun home_serviceRunning_doesNothing() {
        ResumeState.values().forEach { assertEquals(HomeAction.NOTHING, homeAction(it, true)) }
    }
}
