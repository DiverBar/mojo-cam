// SPDX-License-Identifier: GPL-3.0-or-later
package org.example.camremote

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/**
 * Short sounds to get the pet's attention, made in code (no sound files, so no copyright questions).
 * Each is 16 kHz mono 16-bit PCM, about a second, gentle (60 % loudness) and fades in and out
 * so it doesn't click. Pitches stay in a comfortable range for dogs and cats.
 */
object AttentionSounds {
    val NAMES: List<String> = listOf("chime", "whistle", "beep")

    private const val RATE = 16_000
    private const val LOUDNESS = 0.6      // of full scale; the spec allows up to 70 %
    private const val FADE = RATE / 100   // 10 ms

    /** The sound's PCM bytes, or null if there's no sound with that name. */
    fun pcm(name: String): ByteArray? = when (name) {
        "chime" -> finish(note(1_320.0, 0.35) + note(1_050.0, 0.35))
        "whistle" -> finish(glide(1_200.0, 2_400.0, 0.4, 2_400.0, 1_600.0, 0.3))
        "beep" -> finish(beep() + silence(0.08) + beep() + silence(0.08) + beep())
        else -> null
    }

    /** A bell-like note: a tone with a soft overtone that dies away. */
    private fun note(hz: Double, seconds: Double): DoubleArray {
        val n = (seconds * RATE).toInt()
        return DoubleArray(n) { i ->
            val t = i.toDouble() / RATE
            exp(-t * 6) * (sin(2 * PI * hz * t) + 0.3 * sin(2 * PI * 2 * hz * t))
        }
    }

    /** A whistle: pitch slides from [f1] to [f2] over [s1], then from [f2] to [f3] over [s2]. */
    private fun glide(f1: Double, f2: Double, s1: Double, f2b: Double, f3: Double, s2: Double): DoubleArray {
        val n1 = (s1 * RATE).toInt()
        val n2 = (s2 * RATE).toInt()
        val out = DoubleArray(n1 + n2)
        var phase = 0.0
        for (i in out.indices) {
            val hz = if (i < n1) f1 + (f2 - f1) * i / n1 else f2b + (f3 - f2b) * (i - n1) / n2
            phase += 2 * PI * hz / RATE
            out[i] = sin(phase)
        }
        return out
    }

    private fun beep(): DoubleArray = fade(DoubleArray((0.12 * RATE).toInt()) { i -> sin(2 * PI * 1_000.0 * i / RATE) })

    private fun silence(seconds: Double) = DoubleArray((seconds * RATE).toInt())

    /** Soft start and end, so the speaker doesn't click. */
    private fun fade(s: DoubleArray): DoubleArray {
        val f = minOf(FADE, s.size / 2)
        for (i in 0 until f) {
            val g = i.toDouble() / f
            s[i] *= g
            s[s.size - 1 - i] *= g
        }
        return s
    }

    /** Fades the ends, scales to [LOUDNESS] and packs as little-endian 16-bit samples. */
    private fun finish(s: DoubleArray): ByteArray {
        fade(s)
        val peak = s.maxOf { abs(it) }.takeIf { it > 0 } ?: 1.0
        val scale = LOUDNESS * Short.MAX_VALUE / peak
        val out = ByteArray(s.size * 2)
        for (i in s.indices) {
            val v = (s[i] * scale).toInt()
            out[2 * i] = (v and 0xFF).toByte()
            out[2 * i + 1] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }
}
