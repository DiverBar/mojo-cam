// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Test

class InvitesTest {
    private val code = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"

    @Test fun madeInvite() {
        assertEquals(InviteReply.Made("a", code), inviteReply(200, """{"id":"a","code":"$code","ends":0,"listen":false}"""))
    }

    @Test fun inviteReplyWithoutCodeIsOldCamera() {   // a 0.9.5/0.9.6 camera answers an unknown request with its status
        assertEquals(InviteReply.OldCamera, inviteReply(200, """{"recording":false,"seconds":0,"live":true,"build":"0.9.5"}"""))
    }

    @Test fun inviteProblems() {
        assertEquals(InviteReply.Problem("Use a name of 1 to 40 letters."), inviteReply(400, """{"error":"bad name"}"""))
        assertEquals(InviteReply.Problem("There are already 5 unused invites. Wait 15 minutes or remove one."),
            inviteReply(409, """{"error":"too many invites"}"""))
        assertEquals(InviteReply.Problem("Couldn't make the invite (error 500)."), inviteReply(500, ""))
        // httpCall gives -1 with the words already chosen (can't reach, wrong key, too many tries)
        assertEquals(InviteReply.Problem("Can't reach the camera."), inviteReply(-1, "Can't reach the camera."))
    }

    @Test fun endChoices() {
        assertEquals(listOf(1, 7, 30, 0), InviteEnd.values().map { it.days })
        assertEquals(listOf("1 day", "7 days", "30 days", "Never"), InviteEnd.values().map { it.label })
        assertEquals(InviteEnd.DAY, InviteEnd.DEFAULT)
    }


    // ---- the guest's phone
    @Test fun claimReplies() {
        assertEquals(ClaimReply.Claimed("g1", code, 1_800_000_000_000L, true),
            claimReply(200, """{"id":"g1","key":"$code","ends":1800000000000,"listen":true}"""))
        assertEquals(ClaimReply.Used, claimReply(409, """{"error":"invite already used"}"""))
        assertEquals(ClaimReply.Used, claimReply(403, """{"error":"bad key"}"""))
        assertEquals(ClaimReply.Problem("Couldn't join (error 500)."), claimReply(500, ""))
        assertEquals(ClaimReply.Problem("Couldn't join (error 200)."), claimReply(200, """{"recording":false}"""))   // no key in it
    }

    @Test fun guestAccessTexts() {
        val zone = java.time.ZoneId.of("America/New_York")
        val now = java.time.LocalDateTime.of(2026, 11, 30, 9, 0).atZone(zone).toInstant().toEpochMilli()
        val fri = java.time.LocalDateTime.of(2026, 12, 4, 9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals("Guest access · ends Fri Dec 4", guestAccessText(GuestAccess(fri, false), now, zone))
        assertEquals("Guest access · no end date", guestAccessText(GuestAccess(0, false), now, zone))
        assertEquals("Guest access has ended", guestAccessText(GuestAccess(now - 1, false), now, zone))
    }

    @Test fun guestsRunNoBackgroundChecks() {
        assertEquals(false, backgroundChecksWanted(GuestAccess(0, false)))
        assertEquals(true, backgroundChecksWanted(null))
    }


    @Test fun ownerPhoneIsAskedBeforeBecomingAGuest() {
        val owner = PairInfo("192.168.0.20:8765", code, "0f".repeat(16))
        assertEquals(JOIN_AS_GUEST_WARNING, joinAsGuestWarning(owner, null))
        assertEquals(null, joinAsGuestWarning(null, null))                       // nothing paired: just join
        assertEquals(null, joinAsGuestWarning(owner, GuestAccess(0, false)))     // already a guest: a new invite replaces it
    }
}
