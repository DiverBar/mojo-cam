// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/** Phone side of guest invites (stage 2 of "Viewers and guests"). Pure Kotlin (laptop-tested): no org.json. */

/** "Access ends after" on the Invite a guest screen. */
enum class InviteEnd(val days: Int, val label: String) {
    DAY(1, "1 day"), WEEK(7, "7 days"), MONTH(30, "30 days"), NEVER(0, "Never");

    companion object { val DEFAULT = DAY }   // the safest choice is picked unless the owner changes it
}

/** What the camera said to "Make invite code". */
sealed class InviteReply {
    data class Made(val id: String, val code: String) : InviteReply()
    object OldCamera : InviteReply()
    data class Problem(val text: String) : InviteReply()
}

private val CODE = Regex("\"code\":\"([A-Za-z0-9_-]{43})\"")
private val ID = Regex("\"id\":\"([^\"]*)\"")

/**
 * Reads the camera's answer to `POST /viewers/invite`. A camera older than 0.9.7 answers an unknown request with its
 * status (200, no code): that's [InviteReply.OldCamera], so no empty QR code is ever shown. [httpCode] -1 = the phone's
 * request helper already worded the problem (can't reach, wrong key, too many tries) in [body].
 */
fun inviteReply(httpCode: Int, body: String): InviteReply = when {
    httpCode == 200 -> {
        val code = CODE.find(body)?.groupValues?.get(1)
        val id = ID.find(body)?.groupValues?.get(1)
        if (code != null && id != null) InviteReply.Made(id, code) else InviteReply.OldCamera
    }
    httpCode == -1 -> InviteReply.Problem(body)
    httpCode == 400 -> InviteReply.Problem("Use a name of 1 to 40 letters.")
    httpCode == 409 -> InviteReply.Problem("There are already 5 unused invites. Wait 15 minutes or remove one.")
    else -> InviteReply.Problem("Couldn't make the invite (error $httpCode).")
}

/** This phone is a guest of its camera: when its access ends (0 = never) and whether it may listen. */
data class GuestAccess(val endsMs: Long, val listen: Boolean)

/** What the camera said to `POST /viewers/claim`. */
sealed class ClaimReply {
    data class Claimed(val id: String, val key: String, val endsMs: Long, val listen: Boolean) : ClaimReply() {
        override fun toString() = "Claimed($id, <key hidden>, $endsMs, $listen)"
    }
    object Used : ClaimReply()
    data class Problem(val text: String) : ClaimReply()
}

private val KEY = Regex("\"key\":\"([A-Za-z0-9_-]{43})\"")
private val ENDS = Regex("\"ends\":(\\d+)")
private val LISTEN = Regex("\"listen\":(true|false)")

/** Reads the claim answer ([httpCode] straight from the camera). 403 (code unknown or run out) and 409 = used. */
fun claimReply(httpCode: Int, body: String): ClaimReply {
    if (httpCode == 403 || httpCode == 409) return ClaimReply.Used
    val key = KEY.find(body)?.groupValues?.get(1)
    val id = ID.find(body)?.groupValues?.get(1)
    val ends = ENDS.find(body)?.groupValues?.get(1)?.toLongOrNull()
    val listen = LISTEN.find(body)?.groupValues?.get(1)
    if (httpCode != 200 || key == null || id == null || ends == null || listen == null)
        return ClaimReply.Problem("Couldn't join (error $httpCode).")
    return ClaimReply.Claimed(id, key, ends, listen == "true")
}

private val WEEKDAY_DAY = java.time.format.DateTimeFormatter.ofPattern("EEE MMM d", java.util.Locale.US)

/** "Guest access · ends Fri Dec 4", "Guest access · no end date", "Guest access has ended". */
fun guestAccessText(g: GuestAccess, nowMs: Long, zone: java.time.ZoneId): String = when {
    g.endsMs <= 0 -> "Guest access · no end date"
    nowMs >= g.endsMs -> "Guest access has ended"
    else -> "Guest access · ends " + java.time.Instant.ofEpochMilli(g.endsMs).atZone(zone).format(WEEKDAY_DAY)
}

/** Battery and camera alerts run in the background only on an owner's phone (a guest gets none). */
fun backgroundChecksWanted(guest: GuestAccess?): Boolean = guest == null


const val JOIN_AS_GUEST_WARNING = "This phone is connected to a camera as an owner. Joining as a guest replaces that: " +
    "it could then only watch, and its away access would be removed. Continue?"

/** Asked before an owner's phone scans a guest invite (by mistake, or for a test); null = just join. */
fun joinAsGuestWarning(saved: PairInfo?, guest: GuestAccess?): String? =
    if (saved != null && guest == null) JOIN_AS_GUEST_WARNING else null
