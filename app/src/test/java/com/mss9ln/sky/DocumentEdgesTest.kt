package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentEdgesTest {
    private val width = 112
    private val height = 152
    private val polygon = listOf(22 to 24, 94 to 13, 98 to 134, 16 to 126)

    @Test
    fun findsTheCornersOfPageOnALightOrDarkTable() {
        for (inverted in listOf(false, true)) {
            val detected = checkNotNull(DocumentEdges.find(sample(inverted), width, height))
            polygon.zip(detected.corners).forEach { (expected, actual) ->
                assertEquals(expected.first.toFloat(), actual.x * (width - 1), 4f)
                assertEquals(expected.second.toFloat(), actual.y * (height - 1), 4f)
            }
        }
    }

    @Test
    fun flatFramesAndRoundObjectsDoNotTriggerCapture() {
        assertNull(DocumentEdges.find(IntArray(width * height) { 220 }, width, height))
        val circle = IntArray(width * height) { index ->
            val x = index % width - width / 2
            val y = index / width - height / 2
            if (x * x + y * y < 42 * 42) 239 else 58
        }
        assertNull(DocumentEdges.find(circle, width, height))
    }

    @Test
    fun captureWaitsForStabilityAndDoesNotRepeatTheSamePage() {
        val sample = CaptureSample.from(sample(inverted = false), width, height)
        val gate = AutoCaptureGate()
        assertFalse(gate.ready(sample))
        assertFalse(gate.ready(sample))
        assertTrue(gate.ready(sample))
        gate.noteCapture()
        repeat(5) { assertFalse(gate.ready(sample)) }
        val blank = sample.copy(outline = null)
        repeat(3) { assertFalse(gate.ready(blank)) }
        assertFalse(gate.ready(sample))
        assertFalse(gate.ready(sample))
        assertTrue(gate.ready(sample))
    }

    @Test
    fun failedCaptureAllowsTheSamePageAfterItIsStableAgain() {
        val frame = CaptureSample.from(sample(inverted = false), width, height)
        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(frame)) }
        assertTrue(gate.ready(frame))

        gate.retry()

        repeat(2) { assertFalse(gate.ready(frame)) }
        assertTrue(gate.ready(frame))
    }

    @Test
    fun turningPageKeepsTheCorrectionWithThePage() {
        val quad = checkNotNull(DocumentEdges.find(sample(inverted = false), width, height))
        val page = Page("scan", perspective = quad)
        val restored = page.rotate().rotate().rotate().rotate()
        assertEquals(0, restored.turns)
        quad.corners.zip(requireNotNull(restored.perspective).corners).forEach { (expected, actual) ->
            assertEquals(expected.x, actual.x, .0001f)
            assertEquals(expected.y, actual.y, .0001f)
        }
    }

    private fun sample(inverted: Boolean) = IntArray(width * height) { index ->
        val x = index % width
        val y = index / width
        val inside = polygon.indices.all { i ->
            val (ax, ay) = polygon[i]
            val (bx, by) = polygon[(i + 1) % polygon.size]
            (bx - ax) * (y - ay) - (by - ay) * (x - ax) >= 0
        }
        val ink = y % 12 == 1 && x in 35..80
        val value = if (!inside) 54 + x / 5 else if (ink) 32 else 177 + y / 3
        val noise = (x * 79 + y * 43) % 14
        ((if (inverted) 255 - value else value) + noise).coerceIn(0, 255)
    }
}
