// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

/**
 * Turns away an address that keeps sending wrong keys: after [maxWrong] wrong keys it is refused
 * for [firstMs]; every further lockout lasts twice as long, up to [maxMs]. While locked, even the
 * right key is refused (otherwise guessing would carry on for free). A right key while not locked
 * forgets that address. Only DIFFERENT wrong keys count: a guesser must send a new key each time,
 * while an old viewer (after "Disconnect all viewers") repeats its one stale key every second and
 * must not lock its own phone out of scanning the new code. At most [maxAddresses] addresses are
 * remembered (oldest dropped), so a flood from many addresses can't fill the memory.
 */
class Lockout(
    private val now: () -> Long,
    private val maxWrong: Int = 5,
    private val firstMs: Long = 60_000,
    private val maxMs: Long = 3_600_000,
    private val maxAddresses: Int = 1_000
) {
    private class Entry(var wrongs: Int = 0, var lockedUntil: Long = 0, var lockouts: Int = 0) {
        val seen = HashSet<String>()   // SHA-256 of the wrong keys counted since the last lockout (at most maxWrong)
    }

    private val table = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>) = size > maxAddresses
    }

    internal val size: Int @Synchronized get() = table.size

    @Synchronized fun isLocked(addr: String): Boolean {
        val e = table[addr] ?: return false
        return now() < e.lockedUntil
    }

    /** [given] = the key that was sent ("" when none). Stored only as a hash. */
    @Synchronized fun wrong(addr: String, given: String) {
        val e = table.getOrPut(addr) { Entry() }
        if (now() < e.lockedUntil) return
        if (!e.seen.add(fingerprintHex(given.toByteArray()))) return   // the same wrong key again: already counted
        e.wrongs++
        if (e.wrongs >= maxWrong) {
            e.wrongs = 0
            e.seen.clear()
            e.lockouts++
            val shift = (e.lockouts - 1).coerceAtMost(30)
            e.lockedUntil = now() + minOf(firstMs shl shift, maxMs)
        }
    }

    @Synchronized fun right(addr: String) {
        val e = table[addr] ?: return
        if (now() < e.lockedUntil) return
        table.remove(addr)
    }
}
