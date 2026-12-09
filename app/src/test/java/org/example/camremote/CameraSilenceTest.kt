// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraSilenceTest {
    private val t0 = 1_800_000_000_000L
    private val min = 60_000L

    @Test fun verdicts() {
        assertEquals(CheckVerdict.ANSWERED, checkVerdict(answered = true, onCameraWifi = false, homeAnswered = false))
        assertEquals(CheckVerdict.CAMERA_SILENT, checkVerdict(answered = false, onCameraWifi = true, homeAnswered = false))
        assertEquals(CheckVerdict.CAMERA_SILENT, checkVerdict(answered = false, onCameraWifi = false, homeAnswered = true))
        // away and home didn't answer (laptop off, tunnel blocked): never blamed on the camera
        assertEquals(CheckVerdict.UNKNOWN, checkVerdict(answered = false, onCameraWifi = false, homeAnswered = false))
    }

    @Test fun warnsOnceAfter30Minutes() {   // today's case: camera stopped, checks every ~15 min
        var s = SilenceState()
        var a: SilenceAction
        decideSilence(s, CheckVerdict.CAMERA_SILENT, t0).let { a = it.first; s = it.second }
        assertEquals(SilenceAction.NONE, a); assertEquals(t0, s.silentSinceMs)
        decideSilence(s, CheckVerdict.CAMERA_SILENT, t0 + 15 * min).let { a = it.first; s = it.second }
        assertEquals(SilenceAction.NONE, a)
        decideSilence(s, CheckVerdict.CAMERA_SILENT, t0 + 30 * min).let { a = it.first; s = it.second }
        assertEquals(SilenceAction.WARN, a)
        decideSilence(s, CheckVerdict.CAMERA_SILENT, t0 + 45 * min).let { a = it.first; s = it.second }
        assertEquals(SilenceAction.NONE, a)   // only once per silence
    }

    @Test fun answeringClearsAndRearms() {
        val warned = SilenceState(t0, warned = true)
        assertEquals(SilenceAction.CLEAR to SilenceState(), decideSilence(warned, CheckVerdict.ANSWERED, t0 + 50 * min))
        assertEquals(SilenceAction.NONE to SilenceState(), decideSilence(SilenceState(t0), CheckVerdict.ANSWERED, t0 + 5 * min))
    }

    @Test fun unknownChangesNothing() {
        val s = SilenceState(t0)
        assertEquals(SilenceAction.NONE to s, decideSilence(s, CheckVerdict.UNKNOWN, t0 + 60 * min))
        assertEquals(SilenceAction.NONE to SilenceState(), decideSilence(SilenceState(), CheckVerdict.UNKNOWN, t0))
    }

    @Test fun clockBackwardsRestarts() {
        val (a, s) = decideSilence(SilenceState(t0 + 60 * min), CheckVerdict.CAMERA_SILENT, t0)
        assertEquals(SilenceAction.NONE, a); assertEquals(t0, s.silentSinceMs)
    }
}
