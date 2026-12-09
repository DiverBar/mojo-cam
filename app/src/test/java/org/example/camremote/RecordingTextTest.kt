// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecordingTextTest {

    @Test fun length_minutesAndSeconds() {
        assertEquals("0:33", formatLength(32734))
        assertEquals("10:00", formatLength(600000))
    }

    @Test fun length_withHours() { assertEquals("1:02:03", formatLength(3723000)) }

    @Test fun size_roundedMb() {
        assertEquals("5 MB", formatSize(5489397))
        assertEquals("< 1 MB", formatSize(500_000))
    }

    @Test fun free_gbOrMb() {
        assertEquals("Free space: 18.4 GB", formatFree(18796))
        assertEquals("Free space: 900 MB", formatFree(900))
    }

    @Test fun recordingsReply_ok() { assertNull(recordingsReplyProblem("""{"freeMb":1,"recordingNow":false,"recordingSeconds":0,"items":[]}""")) }

    @Test fun recordingsReply_oldCamera() {
        assertEquals("Camera app needs updating", recordingsReplyProblem("""{"recording":false,"seconds":0,"error":null}"""))
    }

    @Test fun recordingsReply_other() { assertEquals("Error", recordingsReplyProblem("""{"error":"recordings: boom"}""")) }

    @Test fun soundReply_played() { assertEquals("Played chime", soundReplyProblem(200, """{"ok":true}""", "chime")) }

    @Test fun soundReplyProblem_oldCamera() {
        assertEquals("Camera app needs updating", soundReplyProblem(200, """{"recording":false,"error":null}""", "beep"))
    }

    @Test fun soundReply_errors() {
        assertEquals("Someone else is talking", soundReplyProblem(409, "", "beep"))
        assertEquals(problemText(ConnectProblem.WRONG_KEY), soundReplyProblem(403, "", "beep"))
        assertEquals(problemText(ConnectProblem.LOCKED), soundReplyProblem(429, "", "beep"))
        assertEquals("Error 500", soundReplyProblem(500, "", "beep"))
    }
}
