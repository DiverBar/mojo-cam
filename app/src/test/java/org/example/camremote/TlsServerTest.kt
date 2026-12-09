// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.net.URL
import java.security.KeyStore
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException

/**
 * Runs the real server over real TLS on this computer, using a test-only certificate
 * (src/test/resources/test-tls.p12, never shipped), and connects the way the viewer will.
 */
class TlsServerTest {
    private val key = "k".repeat(43)
    private lateinit var server: CommandServer
    private lateinit var cert: X509Certificate

    @Before fun start() {
        val ks = KeyStore.getInstance("PKCS12")
        javaClass.classLoader!!.getResourceAsStream("test-tls.p12").use { ks.load(it, "testtest".toCharArray()) }
        cert = ks.getCertificate("test") as X509Certificate
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(ks, "testtest".toCharArray()) }
        val factory = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }.serverSocketFactory
        server = CommandServer(0, ownerOnly(key), Lockout(System::currentTimeMillis), FrameHub()) { """{"ok":true}""" }
        server.makeSecure(factory, null)
        server.start()
    }

    @After fun stop() { server.stop() }

    private fun pinned(fingerprint: String, path: String = "/status"): HttpsURLConnection =
        (URL("https://127.0.0.1:${server.listeningPort}$path").openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = pinnedSocketFactory(fingerprint)
            hostnameVerifier = javax.net.ssl.HostnameVerifier { _, _ -> true }
            setRequestProperty("Authorization", "Bearer $key")
            connectTimeout = 2000; readTimeout = 2000
        }

    @Test fun pinnedClientConnects() {
        val c = pinned(fingerprintHex(cert.encoded))
        assertEquals(200, c.responseCode)
        c.disconnect()
    }

    @Test fun wrongFingerprintIsRejected() {
        try {
            pinned("00".repeat(32)).responseCode
            fail("connected to a camera with the wrong fingerprint")
        } catch (e: SSLHandshakeException) {
            assertTrue("cause chain: $e", generateSequence<Throwable>(e) { it.cause }.any { it is FingerprintMismatch })
        }
    }

    @Test fun plainHttpClientFailsFast() {
        val t0 = System.currentTimeMillis()
        try {
            val c = URL("http://127.0.0.1:${server.listeningPort}/status").openConnection() as java.net.HttpURLConnection
            c.connectTimeout = 2000; c.readTimeout = 2000
            c.setRequestProperty("Authorization", "Bearer $key")
            c.responseCode
            fail("plain HTTP got an answer from the HTTPS-only server")
        } catch (e: IOException) {
            assertTrue("took ${System.currentTimeMillis() - t0} ms", System.currentTimeMillis() - t0 < 3_000)
        }
        assertEquals(200, pinned(fingerprintHex(cert.encoded)).responseCode)   // the server is still fine
    }

    // ---- CameraLink: the way the viewer opens every connection

    private fun link(k: String = key, fp: String = fingerprintHex(cert.encoded), port: Int = server.listeningPort) =
        CameraLink(PairInfo("127.0.0.1:$port", k, fp))

    @Test fun linkSendsKey() {
        assertEquals(200, link().open("status").responseCode)
    }

    @Test fun linkWrongKey() {
        val code = link(k = "w".repeat(43)).open("status").responseCode
        assertEquals(ConnectProblem.WRONG_KEY, problemOf(code, null))
    }

    @Test fun linkWrongFingerprint() {
        try {
            link(fp = "00".repeat(32)).open("status").responseCode
            fail("connected to the wrong camera")
        } catch (e: IOException) {
            assertEquals(ConnectProblem.NOT_MY_CAMERA, problemOf(null, e))
        }
    }

    // A v0.5 camera speaks plain HTTP: the HTTPS attempt just times out, so the viewer asks a plain
    // "hello" (nothing secret in it) to tell "old camera" from "camera off".
    @Test fun linkToPlainServer() {
        val plain = CommandServer(0, ownerOnly(key), Lockout(System::currentTimeMillis), FrameHub()) { """{"ok":true}""" }.also { it.start() }
        try {
            val old = link(port = plain.listeningPort)
            try {
                old.open("status").apply { readTimeout = 1_000 }.responseCode
                fail("an old, plain camera answered over HTTPS")
            } catch (e: IOException) { }
            assertTrue(old.looksLikeOldCamera())
        } finally { plain.stop() }
    }

    @Test fun newCameraIsNotOld() { assertTrue(!link().looksLikeOldCamera()) }

    @Test fun nobodyThereIsNotOld() {
        val port = java.net.ServerSocket(0).use { it.localPort }   // free port, nothing listening
        assertTrue(!link(port = port).looksLikeOldCamera())
    }

    @Test fun linkTagHasNoKey() {
        assertTrue(!link().tag.contains(key))
    }
}

/** A viewer list with one owner whose key is [key] (for tests that only need "the right key"). */
internal fun ownerOnly(key: String) =
    ViewerStore({ null }, {}, System::currentTimeMillis).apply { update { it.add(Viewer("me", "Me", ViewerRole.OWNER, keyHash(key), 0)) } }
