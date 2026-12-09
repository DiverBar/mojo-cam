// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.InputStream

class ViewerStoreTest {
    private var now = 1_800_000_000_000L
    private var saved: String? = null
    private var saves = 0
    private var n = 0
    private fun store(text: String? = null) =
        ViewerStore({ text }, { saved = it; saves++ }, { now }, newId = { "id${n++}" }, newKey = { "key${n++}".padEnd(43, 'k') })

    /** Endless bytes, like a live view; remembers being closed. */
    private class Endless : InputStream() {
        @Volatile var closed = false
        override fun read() = if (closed) -1 else 1
        override fun close() { closed = true }
    }

    @Test fun loadsWhatWasSaved() {
        val s = store()
        s.upgrade(sharedKey = "shared", cameraOwnKey = "own")
        val again = store(saved)
        assertEquals(s.list.items, again.list.items)
        assertEquals(BEFORE_1_0_NAME, again.find("shared")?.name)
    }

    @Test fun upgradeRunsOnce() {
        val s = store()
        s.upgrade("shared", "own")
        val before = s.list.items
        s.upgrade("other", "other2")
        assertEquals(before, s.list.items)
        assertNull(s.find("other"))
    }

    @Test fun everyChangeIsSaved() {
        val s = store()
        s.upgrade("shared", "own")
        val id = s.find("shared")!!.id
        s.update { it.remove(id) }
        assertNull(store(saved).find("shared"))   // a removal survives a restart
    }

    @Test fun addOwnerGivesANewKeyAndKeepsOnlyItsHash() {
        val s = store()
        val (v, key) = s.addOwner("Mike's phone")
        assertEquals(v.id, s.find(key)?.id)
        assertEquals(ViewerRole.OWNER, v.role)
        assertFalse(saved!!.contains(key))   // the key itself is never saved
    }

    @Test fun lastSeenIsSavedAtMostOncePerMinute() {
        val s = store()
        val (v, _) = s.addOwner("me")
        val after = saves
        s.seen(v.id); now += 1_000; s.seen(v.id)
        assertEquals(now, s.list.byId(v.id)!!.lastSeenMs)   // kept in memory at once
        assertTrue(saves - after <= 1)
        now += 61_000; s.seen(v.id)
        assertEquals(now, ViewerList.decode(saved).byId(v.id)!!.lastSeenMs)
    }

    @Test fun removingAViewerClosesItsOpenStreamsOnly() {
        val s = store()
        val (me, _) = s.addOwner("me")
        val (other, _) = s.addOwner("other")
        val mine = Endless(); val theirs = Endless()
        val a = s.guard(me.id, "live", mine)
        val b = s.guard(other.id, "live", theirs)
        assertEquals(1, a.read()); assertEquals(1, b.read())
        s.update { it.remove(other.id) }
        assertTrue(theirs.closed)
        assertEquals(-1, b.read())
        assertFalse(mine.closed)
        assertEquals(1, a.read())
    }

    @Test fun endedAccessStopsTheStreamOnTheNextRead() {
        val s = store()
        val g = Viewer("g", "guest", ViewerRole.GUEST, keyHash("gk"), now, endsMs = now + 1_000)
        s.update { it.add(g) }
        val inner = Endless()
        val stream = s.guard("g", "live", inner)
        assertEquals(1, stream.read())
        now += 1_000
        assertEquals(-1, stream.read(ByteArray(4), 0, 4))
        assertTrue(inner.closed)
    }

    @Test fun closedStreamIsForgotten() {
        val s = store()
        val (me, _) = s.addOwner("me")
        val stream = s.guard(me.id, "live", Endless())
        assertEquals(1, s.openStreams)
        stream.close()
        assertEquals(0, s.openStreams)
    }

    @Test fun firstUseIsSavedAtOnce() {   // so a restart can't mistake a used "New phone" for an unused one
        val s = store()
        val (v, _) = s.addOwner(NEW_PHONE_NAME)
        now += 1_000
        s.seen(v.id)
        assertEquals(now, ViewerList.decode(saved).byId(v.id)!!.lastSeenMs)
    }

    @Test fun removeIfUnused() {
        val s = store()
        val (used, _) = s.addOwner(NEW_PHONE_NAME)
        val (unused, _) = s.addOwner(NEW_PHONE_NAME)
        s.seen(used.id)
        s.removeIfUnused(used.id); s.removeIfUnused(unused.id)
        assertEquals(listOf(used.id), s.list.items.map { it.id })
    }

    @Test fun leftOverUnusedNewPhonesGoAfterTenMinutes() {
        val min = 60_000L
        val list = ViewerList()
            .add(Viewer("fresh", NEW_PHONE_NAME, ViewerRole.OWNER, "h1", now - 9 * min))
            .add(Viewer("stale", NEW_PHONE_NAME, ViewerRole.OWNER, "h2", now - 11 * min))
            .add(Viewer("usedStale", NEW_PHONE_NAME, ViewerRole.OWNER, "h3", now - 11 * min, lastSeenMs = now - 10 * min))
            .add(Viewer("named", "Mike's phone", ViewerRole.OWNER, "h4", now - 60 * min))
        assertEquals(listOf("fresh", "usedStale", "named"), withoutUnusedNewPhones(list, now).items.map { it.id })
    }

    @Test fun ownKeyNameRules() {
        assertEquals("Mike's phone", ownerName("  Mike's phone "))
        assertNull(ownerName(null)); assertNull(ownerName("")); assertNull(ownerName("   "))
        assertNull(ownerName("x".repeat(41)))
        assertNull(ownerName("tab\there"))
        assertNull(ownerName(BEFORE_1_0_NAME)); assertNull(ownerName(THIS_CAMERA_NAME.uppercase()))
        assertNull(ownerName("new phone"))   // a phone must not keep looking unnamed
    }


    // ---- stage 2: invites and guests
    @Test fun inviteThenClaim() {
        val s = store()
        val (inv, code) = s.invite("Mike", 0, false)!!
        assertFalse(s.find(code)!!.claimed)
        val key = s.claim(inv.id)!!
        assertNull(s.find(code))   // the code is used up: a photo of it is worthless
        val g = s.find(key)!!
        assertEquals("Mike", g.name); assertEquals(ViewerRole.GUEST, g.role); assertTrue(g.claimed)
        assertEquals(inv.id, g.id)
        assertEquals(s.list.items, store(saved).list.items)   // saved
    }

    @Test fun secondClaimGetsNothing() {
        val s = store()
        val (inv, _) = s.invite("Mike", 0, false)!!
        assertNotNull(s.claim(inv.id))
        assertNull(s.claim(inv.id))
        assertEquals(1, s.list.items.count { it.id == inv.id })
    }

    @Test fun claimAfterExpiryGetsNothing() {
        val s = store()
        val (inv, _) = s.invite("Mike", 0, false)!!
        now += INVITE_LIFE_MS
        assertNull(s.claim(inv.id))
    }

    @Test fun atMostFiveOpenInvites() {
        val s = store()
        val made = (1..MAX_OPEN_INVITES).map { assertNotNull(s.invite("g$it", 0, false)); it }
        assertEquals(MAX_OPEN_INVITES, made.size)
        assertNull(s.invite("one too many", 0, false))
        s.claim(s.list.items.first { !it.claimed }.id)
        assertNotNull(s.invite("now fits", 0, false))
    }

    @Test fun removeAllGuestsTakesInvitesToo() {
        val s = store()
        s.upgrade("shared", "own")
        val (a, _) = s.invite("A", 0, false)!!
        s.claim(a.id)
        s.invite("B", 0, true)
        s.update { it.removeAllGuests() }
        assertTrue(s.list.items.none { it.role == ViewerRole.GUEST })
        assertEquals(2, s.list.items.size)   // the two owners stay
    }

    @Test fun tidyDropsExpiredInvites() {
        val s = store()
        s.upgrade("shared", "own")
        val (a, _) = s.invite("A", 0, false)!!
        s.claim(a.id)
        val (b, _) = s.invite("B", 0, false)!!
        now += INVITE_LIFE_MS
        s.tidy()
        assertNull(s.list.byId(b.id))
        assertNotNull(s.list.byId(a.id))
        assertEquals(3, s.list.items.size)
    }
}
