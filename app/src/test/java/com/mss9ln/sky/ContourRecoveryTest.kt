package com.mss9ln.sky

import kotlin.math.abs
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContourRecoveryTest {
    private val width = 150
    private val height = 224

    // Slight rotation, perspective and subpixel offsets make short steps near the corners.
    private fun sheet(
        offset: Int,
        table: Int = 65,
        revised: Boolean = false,
        framed: Boolean = false,
    ): CaptureSample {
        val light = IntArray(width * height) { index ->
            val x = index % width - width / 2
            val y = index / width - height / 2
            val u = 100 * x + 5 * y + offset
            val v = 100 * y - 5 * x
            when {
                framed && (abs(u) >= 6600 + 3 * y || abs(v) >= 9000) -> 235
                abs(u) >= 5700 + 3 * y || abs(v) >= 8100 -> table
                revised && x in 20..29 && y in 45..52 -> 50
                else -> 235
            }
        }
        return CaptureSample.from(light, width, height)
    }

    @Test
    fun slightPerspectiveKeepsBothLightAndDarkTablesInTheStableRun() {
        for (desk in listOf(65, 205)) {
            val gate = AutoCaptureGate()
            for ((index, offset) in listOf(25, 50, 75).withIndex()) {
                val frame = sheet(offset, desk)
                assertNotNull(frame.outline)
                if (index < 2) assertFalse(gate.ready(frame)) else assertTrue(gate.ready(frame))
            }
            gate.noteCapture()
            repeat(5) { assertFalse(gate.ready(sheet(50, desk))) }
        }
    }

    @Test
    fun aRejectedHollowFrameDoesNotGainAnOutlineFromTheCornerRetry() {
        assertNull(sheet(50, framed = true).outline)
    }

    @Test
    fun briefContourLossRestartsStabilityAndRetainsDuplicateProtection() {
        val gate = AutoCaptureGate()
        val page = sheet(50)
        val blank = CaptureSample.from(IntArray(width * height) { 65 }, width, height)
        repeat(2) { assertFalse(gate.ready(page)) }
        assertFalse(gate.ready(blank))
        repeat(2) { assertFalse(gate.ready(page)) }
        assertTrue(gate.ready(page))
        gate.noteCapture()
        repeat(2) { assertFalse(gate.ready(blank)) }
        repeat(5) { assertFalse(gate.ready(page)) }
        assertFalse(gate.ready(blank))
        val update = sheet(50, revised = true)
        repeat(2) { assertFalse(gate.ready(update)) }
        assertTrue(gate.ready(update))
    }
}
