// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection

/**
 * Viewer side: every connection to the camera is opened here — HTTPS that accepts only the paired
 * camera's certificate, with the key in the Authorization header (never in the web address).
 * [awayCheck] says whether this phone is away from the camera's Wi-Fi (mobile data or VPN); it is asked
 * on every connection, so leaving or reaching home mid-screen picks the right timeouts by itself.
 */
class CameraLink(val pair: PairInfo, private val awayCheck: () -> Boolean = { false }) {
    private val factory by lazy { pinnedSocketFactory(pair.fingerprint) }

    /** Tells links apart without containing the key (e.g. to notice a new pairing). */
    val tag: String get() = pair.host + "|" + pair.fingerprint

    /** True when this phone reaches the camera the long way round (see [linkTimeouts]). */
    val away: Boolean get() = awayCheck()

    val timeouts: Timeouts get() = linkTimeouts(away)

    fun open(path: String, query: String = "", method: String = "GET"): HttpURLConnection {
        AwayTunnel.markUsed()   // camera in use: the away tunnel (if up) stays up
        val q = if (query.isEmpty()) "" else "?$query"
        return (URL("https://${pair.host}/$path$q").openConnection() as HttpsURLConnection).apply {
            sslSocketFactory = factory
            hostnameVerifier = ANY_NAME
            requestMethod = method
            setRequestProperty("Authorization", "Bearer ${pair.key}")
            val t = timeouts
            connectTimeout = t.connectMs
            readTimeout = t.readMs
        }
    }

    /**
     * True when something at the camera's address answers plain HTTP — an old (v0.5 or earlier)
     * camera. Sends only "GET /status" with nothing secret, over a raw socket (Android blocks plain
     * HTTP for the app otherwise). Call it after a connection failed, on a background thread.
     */
    fun looksLikeOldCamera(): Boolean = try {
        val host = pair.host.substringBeforeLast(':')
        val port = pair.host.substringAfterLast(':').toInt()
        Socket().use { s ->
            s.connect(InetSocketAddress(host, port), 2_500)
            s.soTimeout = 2_500
            s.getOutputStream().apply { write("GET /status HTTP/1.0\r\n\r\n".toByteArray()); flush() }
            val head = ByteArray(5)
            var n = 0
            while (n < 5) { val r = s.getInputStream().read(head, n, 5 - n); if (r < 0) break; n += r }
            n == 5 && String(head, Charsets.US_ASCII) == "HTTP/"
        }
    } catch (e: Exception) { false }

    private companion object {
        // The camera has no name to check; the fingerprint pin (PinnedTrustManager) does the checking.
        val ANY_NAME = HostnameVerifier { _, _ -> true }
    }
}
