// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AttentionSoundsTest {

    private fun samples(b: ByteArray) =
        ShortArray(b.size / 2) { ((b[2 * it + 1].toInt() shl 8) or (b[2 * it].toInt() and 0xFF)).toShort() }

    @Test fun names() {
        assertEquals(listOf("chime", "whistle", "beep"), AttentionSounds.NAMES)
        assertNull(AttentionSounds.pcm("siren"))
    }

    @Test fun sounds_lengths() {
        AttentionSounds.NAMES.forEach {
            val n = samples(AttentionSounds.pcm(it)!!).size
            assertTrue("$it has $n samples", n in 8_000..19_200)     // 0.5–1.2 s at 16 kHz
        }
    }

    @Test fun sounds_softAndBounded() {
        AttentionSounds.NAMES.forEach { name ->
            val s = samples(AttentionSounds.pcm(name)!!)
            val peak = s.maxOf { abs(it.toInt()) }
            assertTrue("$name peak $peak", peak in 3_000..(32_767 * 7 / 10))
            assertTrue("$name start ${s.first()}", abs(s.first().toInt()) < 200)
            assertTrue("$name end ${s.last()}", abs(s.last().toInt()) < 200)
        }
    }
}
