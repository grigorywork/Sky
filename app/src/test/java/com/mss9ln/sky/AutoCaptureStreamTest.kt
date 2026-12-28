package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoCaptureStreamTest {
    private val page = CaptureSample.from(
        IntArray(126 * 224) { i ->
            if (i % 126 in 16..110 && i / 126 in 38..184) 232 else 37
        },
        126, 224,
    ).also { checkNotNull(it.outline) }

    @Test
    fun canceledAnalysisDoesNotAdvanceTheNextShot() {
        val gate = AutoCaptureGate()
        assertFalse(gate.ready(page))
        assertFalse(gate.snapshot().ready(page))
        val second = gate.snapshot()
        assertFalse(second.ready(page))
        gate.accept(second)
        val third = gate.snapshot()
        assertTrue(third.ready(page))
        gate.accept(third)
        gate.noteCapture()

        // A cancelled analysis that thinks the sheet disappeared cannot rearm the shutter.
        val abandoned = gate.snapshot()
        val empty = CaptureSample.from(IntArray(126 * 224), 126, 224)
        repeat(3) { assertFalse(abandoned.ready(empty)) }
        repeat(4) {
            val next = gate.snapshot()
            assertFalse(next.ready(page))
            gate.accept(next)
        }
    }

    @Test
    fun samplesCountTheTimeAlreadySpentCopyingAndComparingFrames() {
        assertEquals(340L, nextSampleDelay(0))
        assertEquals(200L, nextSampleDelay(140))
        assertEquals(90L, nextSampleDelay(340))
        assertEquals(90L, nextSampleDelay(1_600))
    }
}
