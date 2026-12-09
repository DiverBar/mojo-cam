// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownRequestsTest {
    @Test fun upWithNoDownMeanwhileIsStillWanted() {
        val d = DownRequests()
        val t = d.ticket()
        assertTrue(d.stillWanted(t))
    }

    @Test fun aDownDuringTheStartCancelsIt() {
        val d = DownRequests()
        val t = d.ticket()
        d.down()
        assertFalse(d.stillWanted(t))
    }

    @Test fun aLaterStartAfterTheDownIsWantedAgain() {
        val d = DownRequests()
        d.down()
        val t = d.ticket()
        assertTrue(d.stillWanted(t))
    }

    @Test fun whileHeldNoStartIsWanted() {
        val d = DownRequests()
        d.hold()
        assertFalse(d.stillWanted(d.ticket()))
        d.release()
        assertTrue(d.stillWanted(d.ticket()))
    }

    @Test fun holdAlsoCancelsAStartInFlight() {
        val d = DownRequests()
        val t = d.ticket()
        d.hold(); d.release()
        assertFalse(d.stillWanted(t))
    }

    @Test fun aTicketTakenBeforeTheDirectAttemptIsCancelledByADownDuringIt() {
        // MainActivity takes the ticket before trying the camera directly; onPause (down) during that attempt
        // must cancel the tunnel start that follows, even though the start itself begins only afterwards.
        val d = DownRequests()
        val beforeDirect = d.ticket()
        d.down()                     // screen left while the direct /status was still waiting
        assertFalse(d.stillWanted(beforeDirect))
    }
}
