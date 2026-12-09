// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** What the scan screen does with a code it read (camera mode: the camera's code; away mode: the laptop's). */
sealed interface ScanVerdict {
    data class SaveCamera(val pair: PairInfo) : ScanVerdict
    data class SaveAway(val text: String) : ScanVerdict {
        override fun toString() = "SaveAway(<code hidden>)"   // holds this phone's private key
    }
    data class Note(val text: String) : ScanVerdict   // show it and keep scanning
    /** A guest invite: claim it (swap the one-time code for this phone's own key). */
    data class ClaimInvite(val invite: InviteInfo) : ScanVerdict {
        override fun toString() = "ClaimInvite(${invite.host}, <code hidden>)"
    }
}

const val AWAY_CODE_IN_CAMERA_MODE = "That's an away-access code. Tap Set up away access first."
const val CAMERA_CODE_IN_AWAY_MODE = "That's the camera's code. Scan the code on the home computer."
const val SCAN_CAMERA_FIRST = "Scan the camera first."
const val AWAY_STATUS_LINE = "Watching from away (through home)"

/** [cameraHost]: the paired camera's address (away codes are checked against it), or null when none is paired. */
fun scanVerdict(text: String, awayMode: Boolean, cameraHost: String?): ScanVerdict {
    if (!awayMode) {
        parsePairUri(text)?.let { return ScanVerdict.SaveCamera(it) }
        parseInviteUri(text)?.let { return ScanVerdict.ClaimInvite(it) }
        return ScanVerdict.Note(if (isAwayCode(text)) AWAY_CODE_IN_CAMERA_MODE else NOT_A_CAMERA_CODE)
    }
    if (parsePairUri(text) != null || parseInviteUri(text) != null) return ScanVerdict.Note(CAMERA_CODE_IN_AWAY_MODE)
    if (cameraHost == null) return ScanVerdict.Note(SCAN_CAMERA_FIRST)
    return when (val r = checkAwayCode(text, cameraHost)) {
        is AwayCodeResult.Ok -> ScanVerdict.SaveAway(r.text)
        else -> ScanVerdict.Note(awayCodeProblemText(r)!!)
    }
}

/**
 * The tunnel is up but the camera didn't answer. On a Wi-Fi that looks like home: the camera's own text.
 * Otherwise, if the home computer answered the tunnel ([homeAnswered], see [homeAnsweredRecently]): the camera
 * is the silent one; if not: home.
 */
fun tunnelNoAnswer(looksLikeHome: Boolean, homeAnswered: Boolean = false): ConnectProblem = when {
    looksLikeHome -> ConnectProblem.UNREACHABLE
    homeAnswered -> ConnectProblem.CAMERA_NO_ANSWER_AWAY
    else -> ConnectProblem.HOME_NO_ANSWER
}

/** How fresh the laptop's last WireGuard handshake must be to count as "home answered" (WireGuard re-shakes every 2 min). */
const val HOME_HANDSHAKE_FRESH_MS = 180_000L

/** [latestHandshakeMs]: epoch ms of the laptop's last handshake (0 = never). A time in the future is not trusted. */
fun homeAnsweredRecently(latestHandshakeMs: Long, nowMs: Long): Boolean =
    latestHandshakeMs > 0 && nowMs - latestHandshakeMs in 0..HOME_HANDSHAKE_FRESH_MS

/**
 * Show "Watching from away (through home)" only when the tunnel is up AND the camera actually answered (0.9.3):
 * with the tunnel up but the camera silent, the problem text stands alone, so the screen never says "watching"
 * above "the camera doesn't answer".
 */
fun awayLineShown(tunnelUp: Boolean, cameraAnswered: Boolean): Boolean = tunnelUp && cameraAnswered

/** Adds "Watching from away (through home)" to the status; after the RECORDING line, which stays first (and red). */
fun withAwayLine(status: String, tunnelUp: Boolean): String {
    if (!tunnelUp) return status
    val end = recordingLineEnd(status) ?: return "$AWAY_STATUS_LINE\n$status"
    return status.substring(0, end) + "\n" + AWAY_STATUS_LINE + status.substring(end)
}

/**
 * Show the "set battery to Unrestricted" note (0.9.3): only when away access is set up and Android still limits
 * CamRemote in the background — then Android refuses to open the connection home from the 15-minute battery check
 * ("Background start not allowed", seen on the user's phone 2026-11-29).
 */
fun batteryNoteShown(awayCodeSaved: Boolean, unrestricted: Boolean): Boolean = awayCodeSaved && !unrestricted

const val BATTERY_NOTE = "Camera warnings while you're away need Mojo Cam to run in the background. Tap Allow below."
const val ALLOW_BACKGROUND_BUTTON = "Allow"

/** The 15-minute battery check may bring the tunnel up (and down again) only when the screen would, without asking. */
fun batteryJobStartsTunnel(route: AwayRoute, permissionGiven: Boolean, tunnelUp: Boolean): Boolean =
    route == AwayRoute.TUNNEL && permissionGiven && !tunnelUp
