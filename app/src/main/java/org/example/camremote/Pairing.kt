// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.security.MessageDigest
import java.security.SecureRandom

/** What a viewer needs to reach its camera: where it is, the key, and the certificate's fingerprint. */
data class PairInfo(val host: String, val key: String, val fingerprint: String)

const val NOT_A_CAMERA_CODE = "That's not a Mojo Cam camera code."

private const val PREFIX = "camremote://pair?"   // v1 (long) codes, still read
// v2: CAMREMOTE:2/<host:port>/<key, base32>/<first 16 bytes of the fingerprint, base32>. Capitals, digits and
// ".:/" only, so the QR code can use its compact letters-and-digits mode (smaller code, room for strong repair).
private const val PREFIX2 = "CAMREMOTE:2/"

/** The address a phone uses to reach its own camera. */
const val LOOPBACK_HOST = "127.0.0.1:8765"
private val HOST = Regex("^[A-Za-z0-9.-]+:\\d{1,5}$")
private val KEY = Regex("^[A-Za-z0-9_-]{43}$")   // 32 bytes, base64url
private val FINGERPRINT = Regex("^[0-9a-f]{64}$")

/**
 * The text inside the camera's QR code. Short on purpose (45x45 dots at level Q): the key is written
 * in base32 (same key), and only the first 16 bytes (128 bits) of the certificate fingerprint go in,
 * which is still far beyond guessing.
 */
fun pairUri(p: PairInfo): String {
    val key = base64UrlDecode(p.key) ?: error("camera key is not base64url")
    return "$PREFIX2${p.host}/${base32(key)}/${base32(hexBytes(p.fingerprint).copyOf(16))}"
}

/**
 * Reads a scanned QR code; null for anything that isn't a valid camera code. The fingerprint comes
 * back as lowercase hex: 32 characters from a v2 code, 64 from an old v1 code.
 */
fun parsePairUri(text: String): PairInfo? {
    if (text.startsWith(PREFIX2)) {
        val parts = text.removePrefix(PREFIX2).split('/')
        if (parts.size != 3) return null
        val (h, k, f) = parts
        if (!HOST.matches(h) || h.substringAfterLast(':').toInt() !in 1..65535) return null
        if (k.length != 52 || f.length != 26) return null
        val key = base32Decode(k)?.takeIf { it.size == 32 } ?: return null
        val fp = base32Decode(f)?.takeIf { it.size == 16 } ?: return null
        return PairInfo(h, base64Url(key), fp.joinToString("") { "%02x".format(it) })
    }
    if (!text.startsWith(PREFIX)) return null
    val fields = text.removePrefix(PREFIX).split('&').mapNotNull {
        val i = it.indexOf('=')
        if (i <= 0) null else it.substring(0, i) to it.substring(i + 1)
    }.toMap()
    if (fields["v"] != "1") return null
    val h = fields["h"]?.takeIf { HOST.matches(it) } ?: return null
    val port = h.substringAfterLast(':').toInt()
    if (port !in 1..65535) return null
    val k = fields["k"]?.takeIf { KEY.matches(it) } ?: return null
    val f = fields["f"]?.takeIf { FINGERPRINT.matches(it) } ?: return null
    return PairInfo(h, k, f)
}

/** What a guest's phone needs to claim an invite: where the camera is, the one-time invite code, the fingerprint. */
data class InviteInfo(val host: String, val code: String, val fingerprint: String)

// Guest invite: CAMREMOTE:I/<host:port>/<invite code, base32>/<first 16 bytes of the fingerprint, base32>. Same
// compact shape as a v2 camera code, with its own prefix so the two can never be taken for each other.
private const val INVITE_PREFIX = "CAMREMOTE:I/"

/** The text inside an owner's "Invite a guest" QR code. */
fun inviteUri(i: InviteInfo): String {
    val code = base64UrlDecode(i.code) ?: error("invite code is not base64url")
    return "$INVITE_PREFIX${i.host}/${base32(code)}/${base32(hexBytes(i.fingerprint).copyOf(16))}"
}

/** Reads a scanned guest invite; null for anything else. The fingerprint comes back as 32 lowercase hex characters. */
fun parseInviteUri(text: String): InviteInfo? {
    if (!text.startsWith(INVITE_PREFIX)) return null
    val parts = text.removePrefix(INVITE_PREFIX).split('/')
    if (parts.size != 3) return null
    val (h, c, f) = parts
    if (!HOST.matches(h) || h.substringAfterLast(':').toInt() !in 1..65535) return null
    if (c.length != 52 || f.length != 26) return null
    val code = base32Decode(c)?.takeIf { it.size == 32 } ?: return null
    val fp = base32Decode(f)?.takeIf { it.size == 16 } ?: return null
    return InviteInfo(h, base64Url(code), fp.joinToString("") { "%02x".format(it) })
}

/** SHA-256 of a certificate (DER bytes) as 64 lowercase hex characters. */
fun fingerprintHex(der: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }

/** True when [pin] (lowercase hex, 16 to 32 bytes) is the start of the certificate hash [certHex]. */
fun fingerprintMatches(certHex: String, pin: String): Boolean =
    pin.length in 32..64 && pin.length % 2 == 0 && pin.all { it in '0'..'9' || it in 'a'..'f' } && certHex.startsWith(pin)

/** True when the saved pairing points at this phone's own camera (or nothing is saved and this phone is a camera). */
fun isOwnCamera(saved: PairInfo?, ownFp: String?): Boolean =
    ownFp != null && (saved == null || saved.host == LOOPBACK_HOST || fingerprintMatches(ownFp, saved.fingerprint))

/** The "Forget this camera" button shows for a camera on another phone (forgetting its own camera would just re-pair). */
fun canForget(saved: PairInfo?): Boolean = saved != null && saved.host != LOOPBACK_HOST

private fun hexBytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

/** A new camera key: 32 random bytes, base64url without padding (43 characters). */
fun newCameraKey(random: SecureRandom = SecureRandom()): String =
    base64Url(ByteArray(32).also { random.nextBytes(it) })

private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

/** base64url without padding. Written here because java.util.Base64 needs Android 8 (we support 7). */
internal fun base64Url(bytes: ByteArray): String {
    val sb = StringBuilder((bytes.size * 4 + 2) / 3)
    var i = 0
    while (i < bytes.size) {
        val b0 = bytes[i].toInt() and 0xff
        val b1 = if (i + 1 < bytes.size) bytes[i + 1].toInt() and 0xff else 0
        val b2 = if (i + 2 < bytes.size) bytes[i + 2].toInt() and 0xff else 0
        val n = (b0 shl 16) or (b1 shl 8) or b2
        val chars = when (bytes.size - i) { 1 -> 2; 2 -> 3; else -> 4 }
        for (j in 0 until chars) sb.append(ALPHABET[(n shr (18 - 6 * j)) and 0x3f])
        i += 3
    }
    return sb.toString()
}

/** Reverse of [base64Url]; null for characters outside the alphabet or an impossible length. */
internal fun base64UrlDecode(s: String): ByteArray? {
    if (s.length % 4 == 1) return null
    val out = java.io.ByteArrayOutputStream(s.length * 3 / 4)
    var bits = 0; var n = 0
    for (ch in s) {
        val v = ALPHABET.indexOf(ch).takeIf { it >= 0 } ?: return null
        bits = (bits shl 6) or v; n += 6
        if (n >= 8) { n -= 8; out.write((bits shr n) and 0xff) }
    }
    return out.toByteArray()
}

private const val BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

/** RFC 4648 base32 without padding (capitals and 2-7). */
internal fun base32(bytes: ByteArray): String {
    val sb = StringBuilder((bytes.size * 8 + 4) / 5)
    var bits = 0; var n = 0
    for (b in bytes) {
        bits = (bits shl 8) or (b.toInt() and 0xff); n += 8
        while (n >= 5) { n -= 5; sb.append(BASE32[(bits shr n) and 31]) }
    }
    if (n > 0) sb.append(BASE32[(bits shl (5 - n)) and 31])
    return sb.toString()
}

/** Reverse of [base32]; null for other characters or a form [base32] would not write (so each value has one text). */
internal fun base32Decode(s: String): ByteArray? {
    val out = java.io.ByteArrayOutputStream(s.length * 5 / 8)
    var bits = 0; var n = 0
    for (ch in s) {
        val v = BASE32.indexOf(ch).takeIf { it >= 0 } ?: return null
        bits = (bits shl 5) or v; n += 5
        if (n >= 8) { n -= 8; out.write((bits shr n) and 0xff) }
    }
    val bytes = out.toByteArray()
    return bytes.takeIf { base32(it) == s }
}
