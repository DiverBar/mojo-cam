// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509TrustManager

/** The other end's certificate isn't the one this viewer scanned: not our camera. */
class FingerprintMismatch : CertificateException("certificate fingerprint does not match the paired camera")

/**
 * Viewer side: trusts exactly one certificate — the one whose fingerprint came from the camera's
 * QR code (the full hash, or its first 16+ bytes from a short code). No certificate authorities, no names: the camera made its own certificate.
 */
class PinnedTrustManager(private val expected: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw FingerprintMismatch()
        if (!fingerprintMatches(fingerprintHex(leaf.encoded), expected)) throw FingerprintMismatch()
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("viewer does not accept clients")

    override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
}

/** A socket factory for HTTPS that accepts only the camera with [fingerprint]. */
fun pinnedSocketFactory(fingerprint: String): SSLSocketFactory =
    SSLContext.getInstance("TLS").apply { init(null, arrayOf(PinnedTrustManager(fingerprint)), null) }.socketFactory
