// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocketFactory
import javax.security.auth.x500.X500Principal

/**
 * Camera side: the camera's own certificate, made once in the Android keystore (EC P-256). The
 * private key never leaves the keystore. Its fingerprint goes into the "Connect a viewer" QR code,
 * so a viewer can tell this camera from any other device on the Wi-Fi.
 */
object CameraIdentity {
    private const val ALIAS = "camremote-tls"
    private const val DAY = 86_400_000L

    private fun keystore(): KeyStore {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val now = System.currentTimeMillis()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
                initialize(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                            KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                        .setCertificateSubject(X500Principal("CN=CamRemote camera"))
                        .setCertificateSerialNumber(BigInteger.ONE)
                        .setCertificateNotBefore(Date(now - DAY))           // a phone clock a little behind is fine
                        .setCertificateNotAfter(Date(now + 50L * 365 * DAY))
                        .build()
                )
            }.generateKeyPair()
        }
        return ks
    }

    /** For NanoHTTPD's makeSecure: serves HTTPS with this camera's certificate. */
    fun serverSocketFactory(c: Context): SSLServerSocketFactory {
        val ks = keystore()
        Settings.setCertFingerprint(c, fingerprintHex(ks.getCertificate(ALIAS).encoded))
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, null) }
        return SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }.serverSocketFactory
    }

    /** The certificate's fingerprint (64 lowercase hex characters). */
    fun fingerprint(c: Context): String =
        Settings.certFingerprint(c) ?: fingerprintHex(keystore().getCertificate(ALIAS).encoded)
            .also { Settings.setCertFingerprint(c, it) }
}
