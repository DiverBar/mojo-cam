// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraFinderTest {
    private val tried = mutableListOf<String>()
    private fun checker(saved: String = "192.168.0.20:8765", answers: Set<String> = emptySet()) =
        MoveCheck(saved) { host -> tried += host; host in answers }

    @Test fun sameAddressIsNotTried() {
        assertNull(checker().check("192.168.0.20:8765"))
        assertEquals(emptyList<String>(), tried)
    }

    @Test fun newAddressThatAnswersIsTheCamera() {
        assertEquals("192.168.0.40:8765", checker(answers = setOf("192.168.0.40:8765")).check("192.168.0.40:8765"))
    }

    @Test fun addressThatDoesNotAnswerIsIgnored() {
        assertNull(checker().check("192.168.0.41:8765"))
    }

    @Test fun eachAddressIsTriedOnce() {
        val c = checker()
        c.check("192.168.0.41:8765"); c.check("192.168.0.41:8765")
        assertEquals(listOf("192.168.0.41:8765"), tried)
    }

    @Test fun stopsAfterFindingIt() {
        val c = checker(answers = setOf("192.168.0.40:8765", "192.168.0.42:8765"))
        c.check("192.168.0.40:8765")
        assertNull(c.check("192.168.0.42:8765"))
        assertEquals(listOf("192.168.0.40:8765"), tried)
    }

    @Test fun ipv6AddressesAreSkipped() {   // our saved address form is ip:port, which an IPv6 address can't use
        assertNull(checker().check("fe80::1:8765"))
        assertEquals(emptyList<String>(), tried)
    }

    // A late "camera found" answer can arrive after the finder was stopped (screen left): it must be
    // dropped quietly, not crash the app with RejectedExecutionException.
    @Test fun lateAnswerAfterStopIsIgnored() {
        val worker = java.util.concurrent.Executors.newSingleThreadExecutor().apply { shutdownNow() }
        var ran = false
        worker.runIfOpen { ran = true }
        assertEquals(false, ran)
    }
}
