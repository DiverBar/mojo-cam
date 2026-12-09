// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RecordingStoreRulesTest {

    @Test fun route_android10plus_isMediaStore() {
        assertEquals(SaveRoute.MEDIA_STORE, chooseRoute(29, useSd = false, canWriteShared = false))
        assertEquals(SaveRoute.MEDIA_STORE, chooseRoute(33, useSd = true, canWriteShared = false))
    }

    @Test fun route_old_publicWhenAllowed() {
        assertEquals(SaveRoute.PUBLIC_FOLDER, chooseRoute(28, useSd = false, canWriteShared = true))
    }

    @Test fun route_old_privateWithoutPermissionOrOnSd() {
        assertEquals(SaveRoute.PRIVATE_FOLDER, chooseRoute(28, useSd = false, canWriteShared = false))
        assertEquals(SaveRoute.PRIVATE_FOLDER, chooseRoute(24, useSd = true, canWriteShared = true))
    }

    @Test fun segmentName_addsSuffixWhenTaken() {
        val taken = setOf("rec_20261121_101500.mp4", "rec_20261121_101500_1.mp4")
        assertEquals("rec_20261121_101500_2.mp4", segmentName("20261121_101500") { it in taken })
        assertEquals("rec_20261121_101501.mp4", segmentName("20261121_101501") { it in taken })
    }

    @Test fun pick_fallsBackToPrivateAndReports() {
        val priv = FileDestination(File("p.mp4"))
        val msgs = mutableListOf<String>()
        assertSame(priv, pickDestination({ throw IllegalStateException("no volume") }, { priv }) { msgs += it })
        assertEquals(listOf("saving to private folder (no volume)"), msgs)
    }

    @Test fun pick_noSharedRoute_usesPrivateSilently() {
        val priv = FileDestination(File("p.mp4"))
        val msgs = mutableListOf<String>()
        assertSame(priv, pickDestination(null, { priv }) { msgs += it })
        assertTrue(msgs.isEmpty())
    }
}
