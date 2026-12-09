// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    private val fp = "0f".repeat(32)

    private val key = newCameraKey()

    @Test fun uriHasExactShape() {   // key = bytes 0..31, fingerprint = hex of bytes 0..31; capitals only (compact QR mode)
        val k = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8"
        val full = (0 until 32).joinToString("") { "%02x".format(it) }
        assertEquals(
            "CAMREMOTE:2/192.168.0.20:8765/AAAQEAYEAUDAOCAJBIFQYDIOB4IBCEQTCQKRMFYYDENBWHA5DYPQ/AAAQEAYEAUDAOCAJBIFQYDIOB4",
            pairUri(PairInfo("192.168.0.20:8765", k, full))
        )
    }

    @Test fun v2RoundTripKeepsPrefix() {   // parsed fingerprint = first 32 hex chars
        val p = PairInfo("192.168.0.20:8765", key, fp)
        assertEquals(p.copy(fingerprint = fp.take(32)), parsePairUri(pairUri(p)))
    }

    @Test fun stillReadsV1() {
        assertEquals(PairInfo("1.2.3.4:8765", key, fp), parsePairUri("camremote://pair?v=1&h=1.2.3.4:8765&k=$key&f=$fp"))
    }

    @Test fun rejectsBadV2() {
        val k = base32(ByteArray(32)); val f = base32(ByteArray(16))
        listOf(
            "CAMREMOTE:2/1.2.3.4:8765/$k/${f.drop(1)}",
            "CAMREMOTE:2/1.2.3.4:8765/$k/${f}A",
            "CAMREMOTE:2/1.2.3.4:8765/${k.drop(1)}/$f",
            "CAMREMOTE:2/1.2.3.4:8765/$k/$f/X",
            "CAMREMOTE:2/1.2.3.4/$k/$f",
            "CAMREMOTE:2/1.2.3.4:99999/$k/$f",
            "CAMREMOTE:3/1.2.3.4:8765/$k/$f",
            "CAMREMOTE:2/1.2.3.4:8765/$k/${f.lowercase()}",
            "CAMREMOTE:2/1.2.3.4:8765/$k/AAAAAAAAAAAAAAAAAAAAAAAAA1",          // 1 is not base32
            "CAMREMOTE:2/1.2.3.4:8765/$k/AAAAAAAAAAAAAAAAAAAAAAAAAB",          // leftover bits not zero: not the canonical form
        ).forEach { assertNull(it, parsePairUri(it)) }
    }

    @Test fun base32MatchesTheStandard() {   // RFC 4648 test vector, without padding
        assertEquals("MZXW6YTBOI", base32("foobar".toByteArray()))
        assertArrayEquals("foobar".toByteArray(), base32Decode("MZXW6YTBOI"))
    }

    @Test fun base64UrlDecodeIsInverse() {
        val b = ByteArray(16) { (it * 37).toByte() }
        assertArrayEquals(b, base64UrlDecode(base64Url(b)))
        assertNull(base64UrlDecode("ab+c"))
    }

    @Test fun ownCameraByFingerprint() {
        assertTrue(isOwnCamera(null, fp)); assertFalse(isOwnCamera(null, null))
        assertTrue(isOwnCamera(PairInfo("192.168.0.20:8765", "old", fp), fp))           // own Wi-Fi address, stale key
        assertTrue(isOwnCamera(PairInfo("192.168.0.20:8765", "old", fp.take(32)), fp))  // short pin
        assertTrue(isOwnCamera(PairInfo("127.0.0.1:8765", "old", "0".repeat(64)), fp))  // loopback as before
        assertFalse(isOwnCamera(PairInfo("192.168.0.20:8765", key, "f".repeat(64)), fp)) // another camera
    }

    @Test fun rejectsOthers() {
        val bad = listOf(
            "",
            "https://example.com",
            "camremote://pair?v=2&h=1.2.3.4:8765&k=$key&f=$fp",
            "camremote://pair?v=1&h=1.2.3.4:8765&f=$fp",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=$key",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=$key&f=${fp.drop(1)}",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=$key&f=${fp.uppercase()}",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=$key&f=${fp.chunked(2).joinToString(":")}",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=ab+c&f=$fp",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=ab/c&f=$fp",
            "camremote://pair?v=1&h=1.2.3.4:8765&k=abc=&f=$fp",
            "camremote://pair?v=1&h=1.2.3.4&k=$key&f=$fp",
        )
        for (s in bad) assertNull(s, parsePairUri(s))
    }

    @Test fun keyIs43Base64UrlChars() {
        val k = newCameraKey()
        assertTrue(k, Regex("^[A-Za-z0-9_-]{43}$").matches(k))
        assertNotEquals(k, newCameraKey())
    }

    @Test fun base64UrlMatchesTheStandard() {
        val bytes = ByteArray(32) { (it * 37 + 250).toByte() }
        assertEquals(java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes), base64Url(bytes))
    }

    @Test fun fingerprintOfKnownBytes() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            fingerprintHex("abc".toByteArray())
        )
    }

    @Test fun forgetOnlyForAnotherPhonesCamera() {   // a phone watching itself would just pair with itself again
        assertTrue(canForget(PairInfo("192.168.0.20:8765", key, fp)))
        assertFalse(canForget(PairInfo(LOOPBACK_HOST, key, fp)))
        assertFalse(canForget(null))
    }


    // ---- stage 2: guest invite codes
    @Test fun inviteUriRoundTrip() {
        val i = InviteInfo("192.168.0.20:8765", key, fp)
        val text = inviteUri(i)
        assertTrue(text, Regex("^CAMREMOTE:I/[A-Z0-9.:/]+$").matches(text))
        assertEquals(i.copy(fingerprint = fp.take(32)), parseInviteUri(text))
        assertEquals(i.copy(fingerprint = fp.take(32)), parseInviteUri(inviteUri(i.copy(fingerprint = fp.take(32)))))
    }

    @Test fun inviteAndPairCodesDontMix() {
        val inviteText = inviteUri(InviteInfo("192.168.0.20:8765", key, fp))
        val pairText = pairUri(PairInfo("192.168.0.20:8765", key, fp))
        assertNull(parsePairUri(inviteText))
        assertNull(parseInviteUri(pairText))
        assertNull(parseInviteUri("CAMREMOTE:I/192.168.0.20:8765/SHORT/AAAA"))
    }
}
