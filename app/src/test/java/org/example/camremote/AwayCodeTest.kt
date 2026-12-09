// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwayCodeTest {
    private val cam = "192.168.0.20:8765"

    // Like tools/away/wg-phone.sh phone_conf (made-up keys).
    private fun code(allowed: String = "192.168.0.20/32", drop: String? = null, extra: String = "", mojoSection: String = "") = """
        [Interface]
        Address = 10.8.0.4/32
        PrivateKey = cFJpdmF0ZUtleUZvclRlc3RpbmdPbmx5MDEyMzQ1Njc4OTA=
        IncludedApplications = org.example.camremote
        $extra

        [Peer]
        PublicKey = TGFwdG9wUHVibGljS2V5Rm9yVGVzdGluZzAxMjM0NTY3OD0=
        Endpoint = 203.0.113.9:51820
        AllowedIPs = $allowed
        PersistentKeepalive = 25
    """.trimIndent().lines().filterNot { drop != null && it.startsWith(drop) }.joinToString("\n") + mojoSection

    private val section = "\n\n[MojoCam]\nHome = 192.168.50.5:51820\nDesk = 10.8.0.1:8766"

    @Test fun withSection_ok() { assertTrue(checkAwayCode(code(mojoSection = section), cam) is AwayCodeResult.Ok) }

    @Test fun homeDesk_parsed() {
        assertEquals(HomeDesk("192.168.50.5:51820", "10.8.0.1:8766"), homeDeskOf(code(mojoSection = section)))
        assertEquals(HomeDesk("192.168.50.5:51820", "10.8.0.1:8766"),
            homeDeskOf(code(mojoSection = "\n[mojocam]\nhome=192.168.50.5:51820\nDESK = 10.8.0.1:8766")))
    }

    @Test fun noSection_null_and_ok() {
        assertTrue(checkAwayCode(code(), cam) is AwayCodeResult.Ok)
        assertEquals(null, homeDeskOf(code()))
    }

    @Test fun publicHome_broken() {
        val m = "\n[MojoCam]\nHome = 81.2.69.142:51820\nDesk = 10.8.0.1:8766"
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(mojoSection = m), cam))
        assertEquals(null, homeDeskOf(code(mojoSection = m)))
    }

    @Test fun deskOutsideTunnel_broken() {
        for (d in listOf("192.168.50.5:8766", "10.8.0.4:8766", "10.8.0.1:0", "10.8.0.1:65536", "10.8.0.1", "10.8.1.1:8766"))
            assertEquals(d, AwayCodeResult.Broken, checkAwayCode(code(mojoSection = "\n[MojoCam]\nHome = 192.168.50.5:51820\nDesk = $d"), cam))
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(mojoSection = "\n[MojoCam]\nHome = 192.168.50.5:51820"), cam))
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(mojoSection = "\n[MojoCam]\nHome = 192.168.50.5:0\nDesk = 10.8.0.1:8766"), cam))
    }

    @Test fun twoSections_broken() { assertEquals(AwayCodeResult.Broken, checkAwayCode(code(mojoSection = section + section), cam)) }

    @Test fun sectionNeverWidens() {
        assertEquals(AwayCodeResult.TooWide, checkAwayCode(code("192.168.0.0/24", mojoSection = section), cam))
    }

    @Test fun strip_removesOnlySection() {
        val out = withoutMojoSection(code(mojoSection = section))
        val lines = out.lines().map { it.trim() }
        assertTrue("[Interface]" in lines && "[Peer]" in lines && "AllowedIPs = 192.168.0.20/32" in lines)
        assertTrue(lines.none { it.contains("MojoCam", true) || it.startsWith("Home") || it.startsWith("Desk") })
        assertTrue("PersistentKeepalive = 25" in lines)
        assertEquals(code().lines().filter { it.isNotBlank() }, out.lines().filter { it.isNotBlank() })
        assertEquals(code(), withoutMojoSection(code()))
        // a section in the middle leaves the sections after it alone
        val mid = withoutMojoSection(code().replace("\n[Peer]", section + "\n[Peer]"))
        assertTrue(mid.lines().map { it.trim() }.contains("Endpoint = 203.0.113.9:51820"))
    }

    @Test fun good() { assertTrue(checkAwayCode(code(), cam) is AwayCodeResult.Ok) }

    @Test fun notACode() {
        assertEquals(AwayCodeResult.NotAwayCode, checkAwayCode("CAMREMOTE:2/192.168.0.20/ABC/DEF", cam))
        assertEquals(AwayCodeResult.NotAwayCode, checkAwayCode("hello", cam))
        assertTrue(isAwayCode("  \n[Interface]\nAddress = 1.2.3.4/32"))
        assertFalse(isAwayCode("CAMREMOTE:2/x"))
    }

    @Test fun wrongHome() { assertEquals(AwayCodeResult.WrongHome, checkAwayCode(code("10.0.0.5/32"), cam)) }

    @Test fun tooWide() {
        assertEquals(AwayCodeResult.TooWide, checkAwayCode(code("192.168.0.0/24"), cam))
        assertEquals(AwayCodeResult.TooWide, checkAwayCode(code("192.168.0.20/32, 0.0.0.0/0"), cam))
        assertEquals(AwayCodeResult.TooWide, checkAwayCode(code("192.168.0.20/32, 10.8.0.0/24"), cam))
        // a second AllowedIPs line counts too
        assertEquals(AwayCodeResult.TooWide, checkAwayCode(code() + "\nAllowedIPs = 192.168.0.1/32", cam))
    }

    @Test fun broken() {
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(drop = "PrivateKey"), cam))
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(drop = "[Peer]"), cam))
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(drop = "Endpoint"), cam))
        assertEquals(AwayCodeResult.Broken, checkAwayCode(code(drop = "AllowedIPs"), cam))
    }

    @Test fun lockToApp() {
        val locked = lockToApp(code(extra = "ExcludedApplications = com.other\nIncludedApplications = a, b"), "org.example.camremote")
        val lines = locked.lines().map { it.trim() }
        assertEquals(listOf("IncludedApplications = org.example.camremote"), lines.filter { it.startsWith("IncludedApplications") })
        assertTrue(lines.none { it.startsWith("ExcludedApplications") })
        assertEquals("IncludedApplications = org.example.camremote", lines[lines.indexOf("[Interface]") + 1])
        assertTrue(checkAwayCode(locked, cam) is AwayCodeResult.Ok)   // still a good code
    }

    @Test fun problemTexts() {
        assertEquals("This code is for a different home or camera. Use the code from your own home computer.",
            awayCodeProblemText(AwayCodeResult.WrongHome))
        assertEquals("This code opens more than the camera. Ask your helper for a new code from the home computer.",
            awayCodeProblemText(AwayCodeResult.TooWide))
        assertEquals("That code didn't read correctly. Try scanning again.", awayCodeProblemText(AwayCodeResult.Broken))
        assertEquals(null, awayCodeProblemText(AwayCodeResult.Ok("x")))
    }
}
