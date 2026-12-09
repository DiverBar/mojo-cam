// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockoutTest {
    private var t = 0L
    private val l = Lockout({ t })

    private var guess = 0
    /** [n] wrong keys, each one different (as a guesser would send). */
    private fun wrong(n: Int, addr: String = "a") = repeat(n) { l.wrong(addr, "guess${guess++}") }

    @Test fun fourWrongIsNotLocked() {
        wrong(4)
        assertFalse(l.isLocked("a"))
    }

    @Test fun fiveWrongLocksForOneMinute() {
        wrong(5)
        t = 59_999; assertTrue(l.isLocked("a"))
        t = 60_000; assertFalse(l.isLocked("a"))
    }

    @Test fun secondLockoutDoubles() {
        wrong(5)
        t = 60_000
        wrong(5)
        t = 60_000 + 119_999; assertTrue(l.isLocked("a"))
        t = 60_000 + 120_000; assertFalse(l.isLocked("a"))
    }

    @Test fun lockoutCapsAtOneHour() {
        var length = 0L
        repeat(10) {
            val start = t
            wrong(5)
            while (l.isLocked("a")) t += 1_000
            length = t - start
        }
        assertEquals(3_600_000L, length)
    }

    @Test fun rightKeyResets() {
        wrong(4); l.right("a"); wrong(4)
        assertFalse(l.isLocked("a"))
        // after a lockout ended, a right key makes the next lockout 1 minute again
        wrong(1); assertTrue(l.isLocked("a"))
        t = 60_000; l.right("a")
        wrong(5)
        t = 60_000 + 60_000; assertFalse(l.isLocked("a"))
    }

    @Test fun rightKeyWhileLockedDoesNotUnlock() {
        wrong(5)
        t = 1; l.right("a")
        assertTrue(l.isLocked("a"))
    }

    @Test fun addressesAreSeparate() {
        wrong(5, "a")
        assertFalse(l.isLocked("b"))
    }

    @Test fun tableIsCapped() {
        val small = Lockout({ t }, maxAddresses = 3)
        for (a in listOf("a", "b", "c", "d")) { t++; repeat(5) { small.wrong(a, "g$it") } }
        assertTrue(small.size <= 3)
        assertTrue(small.isLocked("d"))
    }

    // After "Disconnect all viewers" an old viewer keeps sending its old key every second. That must not
    // lock its address, or the same phone couldn't connect even after scanning the new code.
    @Test fun sameWrongKeyRepeatedDoesNotLock() {
        repeat(50) { l.wrong("a", "old key") }
        assertFalse(l.isLocked("a"))
    }

    @Test fun repeatsDontHideNewGuesses() {
        repeat(10) { l.wrong("a", "old key") }
        wrong(4)
        assertTrue(l.isLocked("a"))   // the old key counted once + 4 new guesses = 5
    }
}
