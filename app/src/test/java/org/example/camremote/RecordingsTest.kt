// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingsTest {

    @Test fun range_none_isWhole() { assertEquals(ByteRange.Whole, parseRange(null, 1000)) }

    @Test fun range_openEnded() { assertEquals(ByteRange.Part(100, 999), parseRange("bytes=100-", 1000)) }

    @Test fun range_closed_clampsEnd() { assertEquals(ByteRange.Part(100, 999), parseRange("bytes=100-5000", 1000)) }

    @Test fun range_suffix() {
        assertEquals(ByteRange.Part(500, 999), parseRange("bytes=-500", 1000))
        assertEquals(ByteRange.Part(0, 999), parseRange("bytes=-5000", 1000))
    }

    @Test fun range_pastEnd_unsatisfiable() { assertEquals(ByteRange.Unsatisfiable, parseRange("bytes=1000-", 1000)) }

    @Test fun range_malformed_isWhole() {
        listOf("items=0-1", "bytes=a-b", "bytes=5-2", "bytes=0-1,5-6").forEach {
            assertEquals(it, ByteRange.Whole, parseRange(it, 1000))
        }
    }

    @Test fun json_exactShape() {
        assertEquals(
            """{"freeMb":18796,"recordingNow":true,"recordingSeconds":42,"items":[{"id":1234,"name":"rec_20261121_134202.mp4","takenMs":1763750522000,"durationMs":32734,"sizeBytes":5489397}]}""",
            recordingsJson(listOf(RecordingInfo(1234, "rec_20261121_134202.mp4", 1763750522000, 32734, 5489397)), 18796, true, 42)
        )
    }

    @Test fun json_escapesName() {
        assertTrue(recordingsJson(listOf(RecordingInfo(1, "a\"b\\c", 0, 0, 0)), 0, false, 0).contains(""""name":"a\"b\\c""""))
    }
}
