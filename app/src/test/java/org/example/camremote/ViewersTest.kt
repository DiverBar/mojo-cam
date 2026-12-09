// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewersTest {
    private val now = 1_800_000_000_000L
    private val day = 24 * 60 * 60 * 1000L
    private val keyA = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
    private val keyB = "ICEiIyQlJicoKSorLC0uLzAxMjM0NTY3ODk6Ozw9Pj8"
    private fun owner(id: String, key: String, name: String = id) = Viewer(id, name, ViewerRole.OWNER, keyHash(key), now)
    private fun guest(id: String, key: String, ends: Long = 0, listen: Boolean = false) =
        Viewer(id, id, ViewerRole.GUEST, keyHash(key), now, endsMs = ends, listen = listen)

    @Test fun hashIsStableAndNotTheKey() {
        assertEquals(keyHash(keyA), keyHash(keyA))
        assertNotEquals(keyHash(keyA), keyHash(keyB))
        assertFalse(keyHash(keyA).contains(keyA))
    }

    @Test fun findsTheRightViewer() {
        val list = ViewerList().add(owner("a", keyA)).add(guest("b", keyB))
        assertEquals("a", list.find(keyA, now)?.id)
        assertEquals("b", list.find(keyB, now)?.id)
        assertNull(list.find("wrong", now))
        assertNull(list.find(null, now))
        assertNull(list.find("", now))
    }

    @Test fun endedAccessIsRefused() {   // "access ends after 1 day"
        val list = ViewerList().add(guest("g", keyB, ends = now + day))
        assertEquals("g", list.find(keyB, now + day - 1)?.id)
        assertNull(list.find(keyB, now + day))
        assertTrue(list.withoutEnded(now + day).items.isEmpty())
    }

    @Test fun removeOneLeavesTheOthers() {   // the user's case: cut off just the coworker
        val list = ViewerList().add(owner("me", keyA)).add(guest("coworker", keyB)).remove("coworker")
        assertNull(list.find(keyB, now))
        assertEquals("me", list.find(keyA, now)?.id)
    }

    @Test fun cameraPhoneCantBeRemoved() {
        val cam = owner("cam", keyA).copy(removable = false)
        val list = ViewerList().add(cam).add(owner("me", keyB))
        assertEquals(listOf("cam"), list.remove("cam").remove("me").items.map { it.id })
        assertEquals(listOf("cam"), list.removeEveryone().items.map { it.id })
    }

    @Test fun removeAllGuestsKeepsOwners() {
        val list = ViewerList().add(owner("me", keyA)).add(guest("g1", keyB)).add(guest("g2", "k3"))
        assertEquals(listOf("me"), list.removeAllGuests().items.map { it.id })
    }

    @Test fun saveAndLoad() {
        val tricky = "Mike's phone\twith a tab\nand a new line · ünïcode"
        val list = ViewerList().add(owner("a", keyA, tricky).copy(lastSeenMs = now + 5))
            .add(guest("b", keyB, ends = now + 7 * day, listen = true))
        val back = ViewerList.decode(list.encode())
        assertEquals(list.items, back.items)
        assertEquals(1, list.encode().lines().count { it.startsWith("a\t") })   // the name didn't add lines
    }

    @Test fun damagedLineSkipped() {
        val good = ViewerList().add(owner("a", keyA)).encode()
        val back = ViewerList.decode(good + "\nnot\ta\tviewer\n" + "x\tn\tKING\th\t1\t0\t1\t1\t0")
        assertEquals(listOf("a"), back.items.map { it.id })
        assertTrue(ViewerList.decode(null).items.isEmpty())
    }

    @Test fun upgradeKeepsOldPhonesWorking() {   // no rescan after the S6 update
        var n = 0
        val list = upgradeToViewerList(ViewerList(), sharedKey = keyA, cameraOwnKey = keyB, nowMs = now) { "id${n++}" }
        val old = list.find(keyA, now)!!
        assertEquals(BEFORE_1_0_NAME, old.name); assertEquals(ViewerRole.OWNER, old.role); assertTrue(old.removable)
        val cam = list.find(keyB, now)!!
        assertEquals(THIS_CAMERA_NAME, cam.name); assertFalse(cam.removable)
        // runs once: an existing list is left alone
        assertEquals(list.items, upgradeToViewerList(list, "other", "other2", now) { "x" }.items)
        // a brand-new camera (no shared key yet) gets only its own entry
        assertEquals(listOf(THIS_CAMERA_NAME), upgradeToViewerList(ViewerList(), null, keyB, now) { "z" }.items.map { it.name })
    }

    @Test fun whoMayAskWhat() {
        val o = owner("o", keyA)
        listOf("live", "listen", "talk", "start", "stop", "recordings", "recording/5", "events", "motion", "viewers",
            "viewers/remove").forEach { assertTrue(it, viewerMay(o, it)) }
        val g = guest("g", keyB, listen = false)
        assertTrue(viewerMay(g, "live")); assertTrue(viewerMay(g, "status"))
        listOf("listen", "talk", "sound", "start", "stop", "recordings", "recording/5", "events", "motion", "rotate",
            "snapshot", "viewers", "viewers/remove", "viewers/mykey").forEach { assertFalse(it, viewerMay(g, it)) }
        assertTrue(viewerMay(g.copy(listen = true), "listen"))
        val laptop = Viewer("l", "Home laptop", ViewerRole.LAPTOP, keyHash("k"), now)
        assertTrue(viewerMay(laptop, "viewers/away"))
        listOf("live", "status", "listen", "viewers").forEach { assertFalse(it, viewerMay(laptop, it)) }
    }


    // ---- stage 2: invites and guests
    private fun invite(id: String, key: String, created: Long = now) =
        Viewer(id, id, ViewerRole.GUEST, keyHash(key), created, claimed = false)

    @Test fun oldNineFieldListStillLoads() {   // what 0.9.5/0.9.6 saved on the S6 must load unchanged
        val v = Viewer("a1", "dads-phone", ViewerRole.OWNER, keyHash(keyA), now, 0, true, true, now + 5)
        val old = listOf("a1", "dads-phone", "OWNER", keyHash(keyA), now, 0, 1, 1, now + 5).joinToString("\t")
        val got = ViewerList.decode(old).items
        assertEquals(listOf(v), got)
        assertTrue(got[0].claimed)
    }

    @Test fun claimedSurvivesEncodeDecode() {
        val list = ViewerList().add(invite("i", keyA)).add(guest("g", keyB))
        val back = ViewerList.decode(list.encode())
        assertEquals(list.items, back.items)
        assertFalse(back.byId("i")!!.claimed)
        assertTrue(back.byId("g")!!.claimed)
    }

    @Test fun unclaimedMayOnlyClaim() {
        val i = invite("i", keyA).copy(listen = true)
        assertTrue(viewerMay(i, "viewers/claim"))
        listOf("live", "status", "listen", "snapshot", "viewers").forEach { assertFalse(it, viewerMay(i, it)) }
    }

    @Test fun claimedGuestRules() {
        val g = guest("g", keyB)
        assertTrue(viewerMay(g, "live")); assertTrue(viewerMay(g, "status"))
        assertFalse(viewerMay(g, "listen"))
        assertTrue(viewerMay(g.copy(listen = true), "listen"))
        listOf("snapshot", "recordings", "recording/7", "talk", "sound", "start", "stop", "motion", "rotate", "events",
            "viewers", "viewers/remove", "viewers/invite", "viewers/remove-guests", "viewers/claim", "viewers/mykey", "viewers/name")
            .forEach { assertFalse(it, viewerMay(g, it)) }
    }

    @Test fun ownerMayNotClaim() {
        val o = owner("o", keyA)
        assertFalse(viewerMay(o, "viewers/claim"))
        assertTrue(viewerMay(o, "viewers/invite"))
        assertTrue(viewerMay(o, "viewers/remove-guests"))
    }

    @Test fun expiredInviteIsNotFound() {   // an unused invite runs out after 15 minutes
        val list = ViewerList().add(invite("i", keyA, created = now))
        assertEquals("i", list.find(keyA, now + INVITE_LIFE_MS - 1)?.id)
        assertNull(list.find(keyA, now + INVITE_LIFE_MS))
        assertTrue(list.withoutExpiredInvites(now + INVITE_LIFE_MS).items.isEmpty())
        assertEquals(1, list.withoutExpiredInvites(now + INVITE_LIFE_MS - 1).items.size)
    }

    @Test fun guestEndsChoices() {   // 1 day / 7 days / 30 days / never
        assertEquals(now + day, guestEnds(1, now))
        assertEquals(now + 7 * day, guestEnds(7, now))
        assertEquals(now + 30 * day, guestEnds(30, now))
        assertEquals(0L, guestEnds(0, now))
        assertNull(guestEnds(2, now))
        assertNull(guestEnds(-1, now))
    }


    @Test fun claimedEntriesSaveAsNineFields() {   // so the S6 can still be rolled back to 0.9.5/0.9.6 without losing its list
        val text = ViewerList().add(owner("a", keyA)).add(guest("g", keyB)).encode()
        text.lines().forEach { assertEquals(it, 9, it.split('\t').size) }
        assertEquals(10, ViewerList().add(invite("i", keyA)).encode().split('\t').size)
    }
}
