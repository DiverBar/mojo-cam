// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * CamRemote always uses its dark look (dark grey page, grey buttons, #80CBC4 headings), the one the household's phones show
 * (user, 2026-11-30). "DayNight" followed each phone's own setting, so an Android 7 phone (no dark mode, e.g. the
 * Galaxy S3) got the light look with other colours.
 */
class ThemeTest {
    private val manifest = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
        .first { it.exists() }.readText()

    @Test fun alwaysTheDarkLook() {
        assertTrue(manifest.contains("android:theme=\"@style/Theme.AppCompat\""))
        assertTrue(!manifest.contains("DayNight"))
    }
}
