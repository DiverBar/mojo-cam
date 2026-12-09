// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.net.URLDecoder
import java.net.URLEncoder
import java.io.InputStream
import java.security.MessageDigest

/**
 * The camera's list of viewers (1.0, design `2026-11-29-viewers-guests-design.md`). Every phone has its own key; the
 * camera keeps only a hash of each key. Pure Kotlin (laptop-tested): no Android, no org.json.
 */
enum class ViewerRole { OWNER, GUEST, LAPTOP }

data class Viewer(
    val id: String,              // short random id, used by Remove; not secret
    val name: String,            // "Mike's phone", "Phones from before 1.0"
    val role: ViewerRole,
    val keyHash: String,         // keyHash(key): the camera never stores the key itself
    val createdMs: Long,
    val endsMs: Long = 0,        // 0 = never ends
    val listen: Boolean = true,  // guests: may hear the microphone (owners always may)
    val removable: Boolean = true,   // false only for "This camera phone"
    val lastSeenMs: Long = 0,
    val claimed: Boolean = true  // false = a guest invite not used yet: its key is the one-time invite code
) {
    fun ended(nowMs: Long) = endsMs > 0 && nowMs >= endsMs

    /** An invite nobody used within [INVITE_LIFE_MS] is worthless from then on. */
    fun inviteExpired(nowMs: Long) = !claimed && nowMs - createdMs >= INVITE_LIFE_MS
}

/** How long an unused guest invite stays valid (the code on screen closes after 2 minutes anyway). */
const val INVITE_LIFE_MS = 15 * 60_000L
/** At most this many unused invites at once, so the list can't fill up with them. */
const val MAX_OPEN_INVITES = 5

/** SHA-256 of the key, base64url. What the camera stores and compares. */
fun keyHash(key: String): String =
    base64Url(MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8)))

const val BEFORE_1_0_NAME = "Phones from before 1.0"
const val THIS_CAMERA_NAME = "This camera phone"
/** What "Connect a viewer" calls a phone until that phone names itself. */
const val NEW_PHONE_NAME = "New phone"

class ViewerList(val items: List<Viewer> = emptyList()) {

    /**
     * The viewer whose key is [givenKey], or null (unknown key, or its access has ended). Every entry is compared, in
     * constant time, so how long this takes says nothing about which entry matched or how much of a hash was right.
     */
    fun find(givenKey: String?, nowMs: Long): Viewer? {
        if (givenKey.isNullOrEmpty()) return null
        val given = keyHash(givenKey).toByteArray()
        var match: Viewer? = null
        for (v in items) if (MessageDigest.isEqual(given, v.keyHash.toByteArray())) match = v
        return match?.takeIf { !it.ended(nowMs) && !it.inviteExpired(nowMs) }
    }

    fun byId(id: String): Viewer? = items.firstOrNull { it.id == id }

    fun add(v: Viewer): ViewerList = ViewerList(items.filter { it.id != v.id } + v)

    /** Removes one viewer; "This camera phone" can't be removed (the camera would lose its own viewer). */
    fun remove(id: String): ViewerList = ViewerList(items.filter { it.id != id || !it.removable })

    fun removeAllGuests(): ViewerList = ViewerList(items.filter { it.role != ViewerRole.GUEST })

    /** "Remove everyone": only "This camera phone" stays. */
    fun removeEveryone(): ViewerList = ViewerList(items.filter { !it.removable })

    /** Drops entries whose access has ended (kept tidy; they're refused anyway). */
    fun withoutEnded(nowMs: Long): ViewerList = ViewerList(items.filter { !it.ended(nowMs) })

    /** Drops guest invites nobody used in time (they're refused anyway). */
    fun withoutExpiredInvites(nowMs: Long): ViewerList = ViewerList(items.filter { !it.inviteExpired(nowMs) })

    /** The invite [id] becomes that guest's own entry, with the hash of its new key. Only an unclaimed entry changes. */
    fun claim(id: String, newKeyHash: String): ViewerList =
        ViewerList(items.map { if (it.id == id && !it.claimed) it.copy(keyHash = newKeyHash, claimed = true) else it })

    /** Renames viewer [id] in place; does nothing if it's no longer on the list. */
    fun rename(id: String, name: String): ViewerList = ViewerList(items.map { if (it.id == id) it.copy(name = name) else it })

    fun seen(id: String, nowMs: Long): ViewerList = ViewerList(items.map { if (it.id == id) it.copy(lastSeenMs = nowMs) else it })

    /**
     * One line per viewer, tab-separated; names are URL-encoded so tabs and new lines in a name can't break it.
     * Claimed entries keep 0.9.5's 9 fields, so the camera can be rolled back without losing its list; only an unused
     * invite gets a 10th field (0.9.5 would skip that line, which is right: it can't claim invites).
     */
    fun encode(): String = items.joinToString("\n") { v ->
        listOf<Any>(
            v.id, enc(v.name), v.role.name, v.keyHash, v.createdMs, v.endsMs,
            if (v.listen) 1 else 0, if (v.removable) 1 else 0, v.lastSeenMs
        ).plus(if (v.claimed) emptyList() else listOf(0)).joinToString("\t")
    }

    companion object {
        /**
         * Reads [encode]'s text; a damaged line is skipped rather than failing the whole list. Lines of 9 fields
         * (saved by 0.9.5/0.9.6, before invites) load as claimed.
         */
        fun decode(text: String?): ViewerList = ViewerList(text.orEmpty().lines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size != 9 && f.size != 10) return@mapNotNull null
            val role = ViewerRole.values().firstOrNull { it.name == f[2] } ?: return@mapNotNull null
            try {
                Viewer(f[0], dec(f[1]), role, f[3], f[4].toLong(), f[5].toLong(), f[6] == "1", f[7] == "1", f[8].toLong(),
                    claimed = f.size == 9 || f[9] == "1")
            } catch (e: Exception) { null }
        })

        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
        private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")
    }
}

/**
 * Upgrading a camera from 0.9.x: today's shared key becomes one owner entry "Phones from before 1.0", so every phone
 * keeps working without a rescan; the camera's own viewer gets its own entry with [cameraOwnKey], which can't be removed.
 * Does nothing if the list already exists (upgrade runs once).
 */
fun upgradeToViewerList(existing: ViewerList, sharedKey: String?, cameraOwnKey: String, nowMs: Long, newId: () -> String): ViewerList {
    if (existing.items.isNotEmpty()) return existing
    var list = ViewerList().add(Viewer(newId(), THIS_CAMERA_NAME, ViewerRole.OWNER, keyHash(cameraOwnKey), nowMs, removable = false))
    if (!sharedKey.isNullOrEmpty()) list = list.add(Viewer(newId(), BEFORE_1_0_NAME, ViewerRole.OWNER, keyHash(sharedKey), nowMs))
    return list
}

/**
 * What each kind of viewer may ask the camera ([cmd] is the request path without slashes, e.g. "live",
 * "recording/123", "viewers/remove"). Owners: everything. Guests: live view and status, listening only if allowed.
 * The home laptop (stage 3): only the away list. An invite not used yet: only "viewers/claim".
 */
fun viewerMay(v: Viewer, cmd: String): Boolean = when {
    !v.claimed -> cmd == "viewers/claim"   // an invite code may only be swapped for the phone's own key
    cmd == "viewers/claim" -> false
    else -> when (v.role) {
        ViewerRole.OWNER -> true
        ViewerRole.GUEST -> cmd == "live" || cmd == "status" || (cmd == "listen" && v.listen)
        ViewerRole.LAPTOP -> cmd == "viewers/away"
    }
}

/** When a guest's access ends: [days] = 1, 7 or 30 from [nowMs], or 0 = never (returns 0). Null for anything else. */
fun guestEnds(days: Int, nowMs: Long): Long? = when (days) {
    0 -> 0L
    1, 7, 30 -> nowMs + days * 86_400_000L
    else -> null
}

/** A short random id for a viewer entry (used by Remove; not secret). */
fun newViewerId(random: java.security.SecureRandom = java.security.SecureRandom()): String =
    base64Url(ByteArray(6).also { random.nextBytes(it) })

/**
 * The name an owner gives their phone with "Get my own key": trimmed, 1..40 characters, no control characters, and
 * not one of the camera's own names (so nobody can pass for "Phones from before 1.0"). Null if not acceptable.
 */
fun ownerName(raw: String?): String? {
    val s = raw?.trim() ?: return null
    if (s.isEmpty() || s.length > 40 || s.any { it.isISOControl() }) return null
    if (listOf(BEFORE_1_0_NAME, THIS_CAMERA_NAME, NEW_PHONE_NAME).any { s.equals(it, ignoreCase = true) }) return null
    return s
}

/** Unused "New phone" entries more than 10 minutes old (a code shown, then the app stopped before it closed). */
fun withoutUnusedNewPhones(list: ViewerList, nowMs: Long): ViewerList = ViewerList(list.items.filter {
    !(it.name == NEW_PHONE_NAME && it.lastSeenMs == 0L && nowMs - it.createdMs > 10 * 60_000L)
})

/**
 * The camera's viewer list in memory, saved through [save] after every change (a removal must survive a restart).
 * Also keeps track of open live views and listening, so removing a viewer (or its access ending) stops them.
 * Thread-safe; pure Kotlin (laptop-tested).
 */
class ViewerStore(
    load: () -> String?,
    private val save: (String) -> Unit,
    private val now: () -> Long,
    private val newId: () -> String = { newViewerId() },
    private val newKey: () -> String = { newCameraKey() },
    private val seenSaveMs: Long = 60_000
) {
    @Volatile var list: ViewerList = ViewerList.decode(load())
        private set
    private var lastSaveMs = 0L
    private val open = LinkedHashSet<Guarded>()

    internal val openStreams: Int get() = synchronized(this) { open.size }

    /** The viewer sending [key], or null (unknown, or its access has ended). */
    fun find(key: String?): Viewer? = list.find(key, now())

    /** Is viewer [id] still on the list, not ended, and allowed [cmd]? */
    fun allowed(id: String, cmd: String): Boolean {
        val v = list.byId(id) ?: return false
        return !v.ended(now()) && viewerMay(v, cmd)
    }

    /** Changes the list, saves it, and stops the open streams of viewers no longer allowed. */
    fun update(change: (ViewerList) -> ViewerList): ViewerList {
        val refused: List<Guarded>
        synchronized(this) {
            val next = change(list)
            if (next.items != list.items) { list = next; store() }
            refused = open.filter { !allowed(it.id, it.cmd) }
        }
        refused.forEach { it.close() }   // outside the lock: closing may take a moment
        return list
    }

    /** Upgrading from 0.9.x (does nothing once the list exists); see [upgradeToViewerList]. */
    fun upgrade(sharedKey: String?, cameraOwnKey: String) =
        update { upgradeToViewerList(it, sharedKey, cameraOwnKey, now(), newId) }

    /** A new owner entry with a new key. The key is returned once; only its hash is kept. */
    fun addOwner(name: String): Pair<Viewer, String> {
        val key = newKey()
        val v = Viewer(newId(), name, ViewerRole.OWNER, keyHash(key), now())
        update { it.add(v) }
        return v to key
    }

    /**
     * A guest invite: an unclaimed guest entry whose key is a one-time code, returned once (only its hash is kept).
     * Null when [MAX_OPEN_INVITES] unused invites already wait. [endsMs] from [guestEnds].
     */
    fun invite(name: String, endsMs: Long, listen: Boolean): Pair<Viewer, String>? {
        val code = newKey()
        val v = Viewer(newId(), name, ViewerRole.GUEST, keyHash(code), now(), endsMs = endsMs, listen = listen, claimed = false)
        var made = false
        update { l ->
            val tidy = l.withoutExpiredInvites(now())
            if (tidy.items.count { !it.claimed } >= MAX_OPEN_INVITES) tidy else { made = true; tidy.add(v) }
        }
        return if (made) v to code else null
    }

    /**
     * The phone that scanned invite [id] gets its own key, once: checked and changed in one step under the lock, so of
     * two phones claiming at the same moment only one gets a key. Null if already used, run out or removed.
     */
    fun claim(id: String): String? {
        val key = newKey()
        var ok = false
        update { l ->
            val v = l.byId(id)
            if (v == null || v.claimed || v.inviteExpired(now())) l else { ok = true; l.claim(id, keyHash(key)) }
        }
        return if (ok) key else null
    }

    /** Drops run-out invites; called before the list is shown, so they never appear. */
    fun tidy(): ViewerList = update { it.withoutExpiredInvites(now()) }

    /**
     * Notes when a viewer last asked something; saved at most once a minute (not on every picture), except a
     * phone's first time, so a restart can't take a used "New phone" for an unused one.
     */
    @Synchronized fun seen(id: String) {
        val first = list.byId(id)?.lastSeenMs == 0L
        list = list.seen(id, now())
        if (first || now() - lastSaveMs >= seenSaveMs) store()
    }

    /** "Connect a viewer" closed: its entry goes if no phone used the code. */
    fun removeIfUnused(id: String) = update { l -> if (l.byId(id)?.lastSeenMs == 0L) l.remove(id) else l }

    /** Wraps viewer [id]'s endless stream ([cmd] = "live" or "listen") so it ends when the viewer is refused. */
    fun guard(id: String, cmd: String, stream: InputStream): InputStream =
        Guarded(id, cmd, stream).also { synchronized(this) { open += it } }

    private fun store() {
        save(list.encode())
        lastSaveMs = now()
    }

    private inner class Guarded(val id: String, val cmd: String, private val inner: InputStream) : InputStream() {
        @Volatile private var closed = false

        override fun read(): Int = if (ok()) inner.read() else -1
        override fun read(b: ByteArray, off: Int, len: Int): Int = if (ok()) inner.read(b, off, len) else -1
        override fun available(): Int = if (closed) 0 else inner.available()

        /** Checked before every read, so an access that ends by date stops too (no change to the list needed). */
        private fun ok(): Boolean {
            if (closed) return false
            if (!allowed(id, cmd)) { close(); return false }
            return true
        }

        override fun close() {
            if (closed) return
            closed = true
            synchronized(this@ViewerStore) { open -= this }
            inner.close()
        }
    }
}

/** The list for `GET /viewers`: no keys or hashes. [youId] = the asking viewer. */
fun viewersJson(list: ViewerList, youId: String): String = buildString {
    append("{\"you\":\"").append(jsonEscape(youId)).append("\",\"viewers\":[")
    list.items.forEachIndexed { i, v ->
        if (i > 0) append(',')
        append("{\"id\":\"").append(jsonEscape(v.id))
        append("\",\"name\":\"").append(jsonEscape(v.name))
        append("\",\"role\":\"").append(v.role.name.lowercase())
        append("\",\"created\":").append(v.createdMs)
        append(",\"ends\":").append(v.endsMs)
        append(",\"listen\":").append(v.listen)
        append(",\"removable\":").append(v.removable)
        append(",\"lastSeen\":").append(v.lastSeenMs)
        append(",\"claimed\":").append(v.claimed)
        append('}')
    }
    append("]}")
}

/** May this phone ask for its own key? Only while it uses the shared key of before 1.0. */
fun canGetOwnKey(yourName: String) = yourName == BEFORE_1_0_NAME

/** Should this phone be asked for a name? Only while it's still "New phone". */
fun needsName(yourName: String) = yourName == NEW_PHONE_NAME

private val TIME = java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)
private val DAY = java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US)
private val DAY_YEAR = java.time.format.DateTimeFormatter.ofPattern("MMM d, yyyy", java.util.Locale.US)
private val WEEKDAY_DAY = java.time.format.DateTimeFormatter.ofPattern("EEE MMM d", java.util.Locale.US)

/** "never watched", "last watched today 2:10 PM", "… yesterday 9:05 AM", "… Nov 20", "… Dec 31, 2025". */
fun lastWatchedText(lastSeenMs: Long, nowMs: Long, zone: java.time.ZoneId): String {
    if (lastSeenMs <= 0) return "never watched"
    val t = java.time.Instant.ofEpochMilli(lastSeenMs).atZone(zone)
    val today = java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val day = t.toLocalDate()
    return "last watched " + when {
        day == today -> "today " + t.format(TIME)
        day == today.minusDays(1) -> "yesterday " + t.format(TIME)
        day.year == today.year -> t.format(DAY)
        else -> t.format(DAY_YEAR)
    }
}

/** "Owner", "Guest · ends Fri Dec 4", "Guest · no end date", "Guest · ended", "Guest · invite not used yet", "Home computer". */
fun viewerKindText(role: ViewerRole, endsMs: Long, nowMs: Long, zone: java.time.ZoneId, claimed: Boolean = true): String = when (role) {
    ViewerRole.OWNER -> "Owner"
    ViewerRole.LAPTOP -> "Home computer"
    ViewerRole.GUEST -> "Guest · " + when {
        !claimed -> "invite not used yet"
        endsMs <= 0 -> "no end date"
        nowMs >= endsMs -> "ended"
        else -> "ends " + java.time.Instant.ofEpochMilli(endsMs).atZone(zone).format(WEEKDAY_DAY)
    }
}
