// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * What the camera phone should come back to after a restart.
 * Saved on each person's action (and on a failed recording), never by a crash or reboot.
 */
enum class ResumeState {
    OFF, CAMERA, RECORDING;

    companion object {
        /** Reads the saved text ("off", "camera", "recording"); anything else counts as OFF. */
        fun parse(s: String?): ResumeState = values().firstOrNull { it.name.lowercase() == s } ?: OFF
    }
}

/** Things that change what the phone should come back to. */
enum class AutoEvent { CAMERA_STARTED, CAMERA_STOPPED, RECORDING_STARTED, RECORDING_STOPPED, RECORDING_FAILED }

fun nextResumeState(current: ResumeState, event: AutoEvent): ResumeState = when (event) {
    AutoEvent.CAMERA_STARTED -> ResumeState.CAMERA   // a person pressed Start: camera on, not recording
    AutoEvent.CAMERA_STOPPED -> ResumeState.OFF
    AutoEvent.RECORDING_STARTED -> ResumeState.RECORDING
    // A stopped or failed recording (e.g. storage full) comes back as camera only, never recording.
    AutoEvent.RECORDING_STOPPED, AutoEvent.RECORDING_FAILED ->
        if (current == ResumeState.OFF) ResumeState.OFF else ResumeState.CAMERA
}

/** What to do when CamRemote opens as the home screen. */
enum class HomeAction { NOTHING, START_CAMERA, START_RECORDING }

fun homeAction(state: ResumeState, serviceRunning: Boolean): HomeAction = when {
    serviceRunning -> HomeAction.NOTHING   // already going: pressing Home changes nothing
    state == ResumeState.CAMERA -> HomeAction.START_CAMERA
    state == ResumeState.RECORDING -> HomeAction.START_RECORDING
    else -> HomeAction.NOTHING
}
