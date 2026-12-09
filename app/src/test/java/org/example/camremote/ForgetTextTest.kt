// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ForgetTextTest {
    @Test fun reachedWithSectionSaysBothForgotten() =
        assertEquals(FORGOT_BOTH, forgetMessage(reached = true, hasSection = true))

    @Test fun notReachedWithSectionOffersTheChoice() =
        assertEquals(FORGET_UNREACHABLE, forgetMessage(reached = false, hasSection = true))

    @Test fun oldCodeWithoutSectionAsksForHelper() {
        assertEquals(FORGET_OLD_CODE, forgetMessage(reached = true, hasSection = false))
        assertEquals(FORGET_OLD_CODE, forgetMessage(reached = false, hasSection = false))
    }

    @Test fun exactWords() {
        assertEquals("Done. This phone was also removed from the home computer.", FORGOT_BOTH)
        assertEquals("Couldn't reach the home computer, so this phone is still allowed there. Forget now and ask your helper to remove it, or wait until you're home and try again.", FORGET_UNREACHABLE)
        assertEquals("Away access forgotten on this phone. Ask your helper to remove it on the home computer too.", FORGET_OLD_CODE)
        assertEquals("Forget now", FORGET_NOW_BUTTON)
        assertEquals("Wait", FORGET_WAIT_BUTTON)
        assertEquals("Telling the home computer…", FORGET_WAIT)
    }

    @Test fun noTextSaysLaptopOrBox() {
        for (t in listOf(FORGOT_BOTH, FORGET_UNREACHABLE, FORGET_OLD_CODE, FORGET_NOW_BUTTON, FORGET_WAIT_BUTTON, FORGET_WAIT)) {
            assertFalse(t, t.lowercase().contains("laptop"))
            assertFalse(t, Regex("\\bbox\\b").containsMatchIn(t.lowercase()))
        }
    }
}
