package com.mss9ln.sky

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GateRevisionTest {
    @Test
    fun noisyFinePrintStaysCapturedButAnAddedMarkTriggersTheShutter() {
        val width = 126
        val height = 224
        fun frame(noise: Int, gain: Int = 1000, shadow: Boolean = false, stamp: Boolean = false): CaptureSample {
            val light = IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                val printed = x in 19..106 && y in 48..166 && y % 9 < 3 && (x * 13 + y / 9 * 11) % 23 > 7
                val tone = when {
                    x !in (13 + y / 120)..111 || y !in (33 + x / 70)..(186 - x / 110) -> 59
                    stamp && x in 85..93 && y in 174..179 -> 43
                    printed -> 58 + (x * 7 + y * 3) % 50
                    else -> 236
                }
                tone * (gain - if (shadow) 3 * x else 0) / 1000 + (index * 37 + y * 13 + noise) % 7 - 3
            }
            return CaptureSample.from(light, width, height).also { checkNotNull(it.outline) }
        }

        val initial = frame(0)
        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(initial)) }
        assertTrue(gate.ready(initial))
        gate.noteCapture()

        for (same in listOf(frame(31), frame(31, gain = 780), frame(31, shadow = true))) {
            repeat(5) { assertFalse(gate.ready(same)) }
        }
        val update = frame(31, stamp = true)
        repeat(2) { assertFalse(gate.ready(update)) }
        assertTrue(gate.ready(update))
    }
}
