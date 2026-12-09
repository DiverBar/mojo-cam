// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger
import java.security.Principal
import java.security.PublicKey
import java.security.cert.X509Certificate
import java.util.Date

class PinnedTrustTest {

    /** A pretend certificate: only its bytes matter to the trust rule. */
    private class FakeCert(private val bytes: ByteArray) : X509Certificate() {
        override fun getEncoded() = bytes
        override fun checkValidity() = TODO()
        override fun checkValidity(date: Date?) = TODO()
        override fun getVersion(): Int = TODO()
        override fun getSerialNumber(): BigInteger = TODO()
        override fun getIssuerDN(): Principal = TODO()
        override fun getSubjectDN(): Principal = TODO()
        override fun getNotBefore(): Date = TODO()
        override fun getNotAfter(): Date = TODO()
        override fun getTBSCertificate(): ByteArray = TODO()
        override fun getSignature(): ByteArray = TODO()
        override fun getSigAlgName(): String = TODO()
        override fun getSigAlgOID(): String = TODO()
        override fun getSigAlgParams(): ByteArray = TODO()
        override fun getIssuerUniqueID(): BooleanArray = TODO()
        override fun getSubjectUniqueID(): BooleanArray = TODO()
        override fun getKeyUsage(): BooleanArray = TODO()
        override fun getBasicConstraints(): Int = TODO()
        override fun verify(key: PublicKey?) = TODO()
        override fun verify(key: PublicKey?, sigProvider: String?) = TODO()
        override fun toString() = "FakeCert"
        override fun getPublicKey(): PublicKey = TODO()
        override fun hasUnsupportedCriticalExtension() = false
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
    }

    private val mine = "my camera".toByteArray()

    @Test fun acceptsMatchingCert() {
        PinnedTrustManager(fingerprintHex(mine)).checkServerTrusted(arrayOf(FakeCert(mine)), "EC")
    }

    @Test fun rejectsOtherCert() {
        assertThrows(FingerprintMismatch::class.java) {
            PinnedTrustManager(fingerprintHex(mine)).checkServerTrusted(arrayOf(FakeCert("fake".toByteArray())), "EC")
        }
    }

    @Test fun rejectsEmptyChain() {
        assertThrows(FingerprintMismatch::class.java) {
            PinnedTrustManager(fingerprintHex(mine)).checkServerTrusted(arrayOf(), "EC")
        }
    }

    @Test fun acceptsPrefixPin() {
        PinnedTrustManager(fingerprintHex(mine).take(32)).checkServerTrusted(arrayOf(FakeCert(mine)), "EC")
    }

    @Test fun rejectsShortOrBadPins() {   // an empty or short pin must never trust every certificate
        listOf("", fingerprintHex(mine).take(30), fingerprintHex(mine).take(33), fingerprintHex(mine).take(32).uppercase()).forEach { pin ->
            assertThrows(FingerprintMismatch::class.java) { PinnedTrustManager(pin).checkServerTrusted(arrayOf(FakeCert(mine)), "EC") }
        }
    }
}
