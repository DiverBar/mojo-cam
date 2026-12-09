// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EventLogTest {

    @get:Rule val tmp = TemporaryFolder()

    private fun ev(id: Long, time: Long, rec: String = "rec_$id.mp4", manual: Boolean = false) =
        MotionEvent(id, time, 12, rec, if (manual) 30 else 0, manual)

    @Test fun format_parse_roundTrip() {
        val e = listOf(ev(1, 1000), ev(2, 2000, manual = true))
        assertEquals(e, parseEvents(e.joinToString("\n") { formatEvent(it) }))
    }

    // A power cut can leave half a line; the good lines must survive.
    @Test fun parse_skipsBadLines() {
        val text = formatEvent(ev(1, 1000)) + "\n" + "3\t30" + "\n\n" + "garbage" + "\n" + formatEvent(ev(2, 2000))
        assertEquals(listOf(ev(1, 1000), ev(2, 2000)), parseEvents(text))
    }

    @Test fun trim_keepsNewest() {
        val all = (1L..10L).map { ev(it, it * 1000) }
        assertEquals((6L..10L).map { ev(it, it * 1000) }.toSet(), trimEvents(all, 5).toSet())
    }

    @Test fun json_newestFirst_dropsMissingRecordings() {
        val json = eventsJson(listOf(ev(1, 1000), ev(2, 3000), ev(3, 2000, rec = "gone.mp4")), setOf("rec_1.mp4", "rec_2.mp4"))
        assertEquals(
            """[{"id":2,"time":3000,"seconds":12,"recording":"rec_2.mp4","offset":0,"manual":false},""" +
                """{"id":1,"time":1000,"seconds":12,"recording":"rec_1.mp4","offset":0,"manual":false}]""",
            json
        )
    }

    @Test fun json_escapesNames() {
        val json = eventsJson(listOf(ev(1, 1000, rec = "a\"b.mp4")), setOf("a\"b.mp4"))
        assertEquals(true, json.contains(""""recording":"a\"b.mp4""""))
    }

    @Test fun store_addAndReadBack() {
        val store = EventStore(tmp.newFile("events.tsv"))
        store.add(ev(1, 1000)); store.add(ev(2, 2000))
        assertEquals(listOf(ev(1, 1000), ev(2, 2000)), EventStore(tmp.root.resolve("events.tsv")).all())
    }

    @Test fun store_nextIdIncreases() {
        val store = EventStore(tmp.root.resolve("e.tsv"))
        assertEquals(1L, store.nextId())
        store.add(ev(store.nextId(), 1000))
        assertEquals(2L, store.nextId())
    }
}
