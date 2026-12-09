// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ViewerTextTest {
    private val zone = ZoneId.of("America/New_York")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()
    private val now = at(2026, 11, 29, 21, 45)

    @Test fun lastWatched() {
        assertEquals("never watched", lastWatchedText(0, now, zone))
        assertEquals("last watched today 2:10 PM", lastWatchedText(at(2026, 11, 29, 14, 10), now, zone))
        assertEquals("last watched yesterday 9:05 AM", lastWatchedText(at(2026, 11, 28, 9, 5), now, zone))
        assertEquals("last watched Nov 20", lastWatchedText(at(2026, 11, 20, 12, 0), now, zone))
        assertEquals("last watched Dec 31, 2025", lastWatchedText(at(2025, 12, 31, 12, 0), now, zone))
    }

    @Test fun kind() {
        assertEquals("Owner", viewerKindText(ViewerRole.OWNER, 0, now, zone))
        assertEquals("Guest · no end date", viewerKindText(ViewerRole.GUEST, 0, now, zone))
        assertEquals("Guest · ends Fri Dec 4", viewerKindText(ViewerRole.GUEST, at(2026, 12, 4, 9, 0), now, zone))
        assertEquals("Guest · ended", viewerKindText(ViewerRole.GUEST, now, now, zone))
        assertEquals("Home computer", viewerKindText(ViewerRole.LAPTOP, 0, now, zone))
    }

    @Test fun whichButtonsAPhoneGets() {
        assertTrue(canGetOwnKey(BEFORE_1_0_NAME)); assertFalse(canGetOwnKey("Mike's phone")); assertFalse(canGetOwnKey(NEW_PHONE_NAME))
        assertTrue(needsName(NEW_PHONE_NAME)); assertFalse(needsName("Mike's phone")); assertFalse(needsName(BEFORE_1_0_NAME))
    }


    @Test fun inviteNotUsedText() {
        assertEquals("Guest · invite not used yet", viewerKindText(ViewerRole.GUEST, 0, now, zone, claimed = false))
        assertEquals("Guest · no end date", viewerKindText(ViewerRole.GUEST, 0, now, zone))
    }
}
