// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MotionClipsTest {

    private val c = MotionClips(stopAfterMs = 10_000)

    /** Motion on from [from] until [to] (exclusive), checked every 500 ms; returns every action that wasn't None. */
    private fun run(from: Long, to: Long, motion: Boolean, watching: Boolean = true, manual: Boolean = false): List<Pair<Long, ClipAction>> {
        val out = mutableListOf<Pair<Long, ClipAction>>()
        var t = from
        while (t < to) {
            val a = c.tick(t, motion, watching, manual)
            if (a != ClipAction.None) out += t to a
            t += 500
        }
        return out
    }

    @Test fun motionStartsClip() { assertEquals(ClipAction.StartClip, c.tick(0, true, true, false)) }

    @Test fun endsTenSecondsAfterLastMotion() {
        run(0, 3_000, true)                       // last motion at 2 500
        assertEquals(ClipAction.None, c.tick(12_499, false, true, false))
        assertEquals(ClipAction.EndClip(0, 12_500), c.tick(12_500, false, true, false))
    }

    // Someone pausing mid-room must stay one clip, not several short ones.
    @Test fun pausesShorterThan10s_stayOneClip() {
        val actions = run(0, 2_000, true) + run(2_000, 9_000, false) + run(9_000, 10_000, true) + run(10_000, 25_000, false)
        assertEquals(listOf(0L to ClipAction.StartClip, 19_500L to ClipAction.EndClip(0, 19_500)), actions)
    }

    @Test fun watchSwitchedOff_endsClip() {
        c.tick(0, true, true, false)
        assertEquals(ClipAction.EndClip(0, 5_000), c.tick(5_000, true, false, false))
    }

    @Test fun manualRecording_marksOnRisingEdgeOnly() {
        assertEquals(ClipAction.None, c.tick(500, false, true, true))
        assertEquals(ClipAction.Mark(1_000), c.tick(1_000, true, true, true))
        assertEquals(ClipAction.None, c.tick(1_500, true, true, true))
        assertEquals(ClipAction.None, c.tick(3_000, false, true, true))
        assertEquals(ClipAction.Mark(4_000), c.tick(4_000, true, true, true))
    }

    // A person pressed Stop during a clip: it ends, and motion can't restart it straight away.
    @Test fun manualStop_endsClip_noImmediateRestart() {
        c.tick(0, true, true, false)
        c.manualStopped(3_000)
        assertFalse(c.clipRunning)
        assertEquals(ClipAction.None, c.tick(3_500, true, true, false))
        assertEquals(emptyList<Pair<Long, ClipAction>>(), run(4_000, 9_500, false))   // quiet from 4 000 to 9 000 = 5 s
        assertEquals(ClipAction.StartClip, c.tick(9_500, true, true, false))
    }

    // Seen on the S6: saving the file can pause motion checks for a moment right after Stop.
    // A brief gap like that is not the room going quiet, so motion must not start a new clip.
    @Test fun manualStop_briefGap_doesNotRestart() {
        c.tick(0, true, true, false)
        c.manualStopped(3_000)
        assertEquals(ClipAction.None, c.tick(3_500, false, true, false))
        assertEquals(ClipAction.None, c.tick(4_000, false, true, false))
        assertEquals(emptyList<Pair<Long, ClipAction>>(), run(4_500, 9_000, true))
    }

    @Test fun manualStart_takesOverClip() {
        c.tick(0, true, true, false)
        c.manualStarted()
        assertFalse(c.clipRunning)
        assertEquals(emptyList<Pair<Long, ClipAction>>(), run(500, 20_000, false, manual = true))
    }
}
