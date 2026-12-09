// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AwayFlowTest {
    private val cam = "192.168.0.20:8765"
    private val cameraCode = pairUri(PairInfo(cam, "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", "0f".repeat(32)))
    private val awayCode = """
        [Interface]
        Address = 10.8.0.4/32
        PrivateKey = cFJpdmF0ZUtleUZvclRlc3RpbmdPbmx5MDEyMzQ1Njc4OTA=
        [Peer]
        PublicKey = TGFwdG9wUHVibGljS2V5Rm9yVGVzdGluZzAxMjM0NTY3OD0=
        Endpoint = 203.0.113.9:51820
        AllowedIPs = 192.168.0.20/32
    """.trimIndent()

    @Test fun cameraMode_cameraCodeSaves() { assertTrue(scanVerdict(cameraCode, awayMode = false, cameraHost = null) is ScanVerdict.SaveCamera) }

    @Test fun cameraMode_awayCodeExplains() {
        assertEquals(ScanVerdict.Note("That's an away-access code. Tap Set up away access first."),
            scanVerdict(awayCode, awayMode = false, cameraHost = cam))
    }

    @Test fun cameraMode_junk() { assertEquals(ScanVerdict.Note(NOT_A_CAMERA_CODE), scanVerdict("hello", awayMode = false, cameraHost = cam)) }

    @Test fun awayMode_goodCodeSaves() { assertEquals(ScanVerdict.SaveAway(awayCode), scanVerdict(awayCode, awayMode = true, cameraHost = cam)) }

    @Test fun awayMode_cameraCodeExplains() {
        assertEquals(ScanVerdict.Note("That's the camera's code. Scan the code on the home computer."),
            scanVerdict(cameraCode, awayMode = true, cameraHost = cam))
    }

    @Test fun awayMode_refusedCodes() {
        assertEquals(ScanVerdict.Note("This code is for a different home or camera. Use the code from your own home computer."),
            scanVerdict(awayCode.replace("192.168.0.20/32", "10.0.0.5/32"), awayMode = true, cameraHost = cam))
        assertEquals(ScanVerdict.Note("This code opens more than the camera. Ask your helper for a new code from the home computer."),
            scanVerdict(awayCode.replace("192.168.0.20/32", "192.168.0.0/24"), awayMode = true, cameraHost = cam))
    }

    @Test fun awayMode_noCameraYet() {
        assertEquals(ScanVerdict.Note("Scan the camera first."), scanVerdict(awayCode, awayMode = true, cameraHost = null))
    }

    @Test fun saveAwayHidesCode() { assertTrue("PrivateKey" !in ScanVerdict.SaveAway(awayCode).toString()) }

    @Test fun throughTunnelNoAnswer() {
        assertEquals(ConnectProblem.HOME_NO_ANSWER, tunnelNoAnswer(looksLikeHome = false))
        assertEquals(ConnectProblem.UNREACHABLE, tunnelNoAnswer(looksLikeHome = true))   // café-like-home: camera text
        // 0.9.2: the laptop answered the tunnel, so the camera is the silent one
        assertEquals(ConnectProblem.CAMERA_NO_ANSWER_AWAY, tunnelNoAnswer(looksLikeHome = false, homeAnswered = true))
        assertEquals(ConnectProblem.UNREACHABLE, tunnelNoAnswer(looksLikeHome = true, homeAnswered = true))
    }

    @Test fun homeHandshakeFreshness() {
        val now = 1_800_000_000_000L
        assertEquals(false, homeAnsweredRecently(0L, now))                       // never shook hands
        assertTrue(homeAnsweredRecently(now - 5_000, now))                        // just now
        assertTrue(homeAnsweredRecently(now - HOME_HANDSHAKE_FRESH_MS, now))      // right at the limit
        assertEquals(false, homeAnsweredRecently(now - HOME_HANDSHAKE_FRESH_MS - 1, now))   // too old
        assertEquals(false, homeAnsweredRecently(now + 60_000, now))              // clock in the future: not trusted
    }

    @Test fun cameraNoAnswerAwayText() {
        assertTrue(problemText(ConnectProblem.CAMERA_NO_ANSWER_AWAY).startsWith("Home answers, but the camera doesn't."))
    }

    @Test fun awayLineOnlyWhenCameraAnswers() {   // 0.9.3: never "watching" above "the camera doesn't answer"
        assertTrue(awayLineShown(tunnelUp = true, cameraAnswered = true))
        assertEquals(false, awayLineShown(tunnelUp = true, cameraAnswered = false))
        assertEquals(false, awayLineShown(tunnelUp = false, cameraAnswered = true))
        assertEquals(false, awayLineShown(tunnelUp = false, cameraAnswered = false))
    }

    @Test fun batteryNoteRule() {   // 0.9.3
        assertTrue(batteryNoteShown(awayCodeSaved = true, unrestricted = false))
        assertEquals(false, batteryNoteShown(awayCodeSaved = true, unrestricted = true))
        assertEquals(false, batteryNoteShown(awayCodeSaved = false, unrestricted = false))
    }

    @Test fun awayStatusLine() {
        assertEquals("Watching from away (through home)\nIdle", withAwayLine("Idle", tunnelUp = true))
        assertEquals("Idle", withAwayLine("Idle", tunnelUp = false))
        assertEquals(17, recordingLineEnd("RECORDING 0:00:05\nx"))   // the red RECORDING words stay first (0.8.4)
        assertEquals("RECORDING 0:00:05\nWatching from away (through home)\nFree", withAwayLine("RECORDING 0:00:05\nFree", tunnelUp = true))
    }

    // Battery check while away (ruling 2026-11-23): only with a saved code, the permission already given,
    // and a tunnel that isn't up yet (then this job also takes it down again).
    @Test fun batteryJobTunnel() {
        assertTrue(batteryJobStartsTunnel(AwayRoute.TUNNEL, permissionGiven = true, tunnelUp = false))
        assertEquals(false, batteryJobStartsTunnel(AwayRoute.TUNNEL, permissionGiven = false, tunnelUp = false))   // never prompts
        assertEquals(false, batteryJobStartsTunnel(AwayRoute.TUNNEL, permissionGiven = true, tunnelUp = true))     // the screen's tunnel
        assertEquals(false, batteryJobStartsTunnel(AwayRoute.NOT_SET_UP, permissionGiven = true, tunnelUp = false))
        assertEquals(false, batteryJobStartsTunnel(AwayRoute.OTHER_VPN, permissionGiven = true, tunnelUp = false))
        assertEquals(false, batteryJobStartsTunnel(AwayRoute.DIRECT, permissionGiven = true, tunnelUp = false))
    }


    // ---- stage 2: a guest's invite code
    private val invite = InviteInfo("192.168.0.20:8765", "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8", "0f".repeat(16))

    @Test fun inviteCodeInCameraModeIsClaim() {
        assertEquals(ScanVerdict.ClaimInvite(invite), scanVerdict(inviteUri(invite), awayMode = false, cameraHost = null))
    }

    @Test fun inviteCodeInAwayModeIsRefused() {
        assertEquals(ScanVerdict.Note(CAMERA_CODE_IN_AWAY_MODE), scanVerdict(inviteUri(invite), awayMode = true, cameraHost = "192.168.0.20:8765"))
    }
}
