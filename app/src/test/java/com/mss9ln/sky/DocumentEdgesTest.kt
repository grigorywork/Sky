package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.zip.GZIPInputStream
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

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
    fun reusesTheCaptureWorkspaceAcrossFramesAndChangesInFrameSize() {
        val workspace = DocumentEdges.Workspace()
        val ordinary = sample(inverted = false)
        val first = checkNotNull(workspace.find(ordinary, width, height))
        val rotated = IntArray(ordinary.size) { index ->
            ordinary[(height - 1 - index % height) * width + index / height]
        }
        assertEquals(DocumentEdges.find(rotated, height, width), workspace.find(rotated, height, width))
        val paddedHeight = height + 12
        val padded = IntArray(width * paddedHeight) { index -> ordinary.getOrElse(index) { ordinary.last() } }
        assertEquals(DocumentEdges.find(padded, width, paddedHeight), workspace.find(padded, width, paddedHeight))
        assertNull(workspace.find(IntArray(160 * 220) { 180 }, 160, 220))
        val inverted = sample(inverted = true)
        assertEquals(DocumentEdges.find(inverted, width, height), workspace.find(inverted, width, height))
        assertEquals(first, workspace.find(ordinary, width, height))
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
    fun aShadowDoesNotTurnAClippedSheetIntoACompleteOutline() {
        val frameWidth = 144
        val frameHeight = 224
        val pixels = IntArray(frameWidth * frameHeight) { index ->
            val x = index % frameWidth
            val y = index / frameWidth
            if (x <= 111 && y in 24..198) {
                val darkness = ((65 - x) / 11.0).coerceIn(0.0, 1.0)
                val ink = y % 13 == 0 && y in 37..185 && x in 40..98
                146 - (darkness * 48).roundToInt() - if (ink) 42 else 0
            } else {
                91 + (22 * sin(x * .43 + y * .12)).roundToInt() + (x * 317 + y * 211) % 13 - 6
            }
        }
        assertNull(DocumentEdges.find(pixels, frameWidth, frameHeight))
    }

    @Test
    fun recognizesAnAlignedPrintedSheetWithInkNearTheEdge() {
        val frameWidth = 128
        val frameHeight = 224
        val left = frameWidth / 7
        val top = frameHeight / 7
        val right = 6 * frameWidth / 7 - 1
        val bottom = 6 * frameHeight / 7 - 1
        val pixels = IntArray(frameWidth * frameHeight) { index ->
            val x = index % frameWidth
            val y = index / frameWidth
            when {
                x !in left..right || y !in top..bottom -> 32
                x > left + 10 && x < 5 * frameWidth / 7 && y % 9 < 2 && x % 6 < 4 -> 55
                else -> 224
            }
        }
        val outline = checkNotNull(DocumentEdges.find(pixels, frameWidth, frameHeight))
        val expected = listOf(left to top, right to top, right to bottom, left to bottom)
        expected.zip(outline.corners).forEach { (point, actual) ->
            assertEquals(point.first.toFloat(), actual.x * (frameWidth - 1), 2f)
            assertEquals(point.second.toFloat(), actual.y * (frameHeight - 1), 2f)
        }
    }

    @Test
    fun autoCaptureFindsDarkPrintOnPaperCloseToTheDeskTone() {
        val light = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val paper = x in 17..96 && y in 16..132
            val printed = x in 25..86 && y in 26..125 && y % 9 < 2 && x % 6 < 4
            val level = when {
                !paper -> 215
                printed -> 65
                else -> 231
            }
            level + (x * 37 + y * 17) % 3
        }

        val sample = CaptureSample.from(light, width, height)
        val outline = checkNotNull(sample.outline)
        val corners = listOf(17 to 16, 96 to 16, 96 to 132, 17 to 132)
        corners.zip(outline.corners).forEach { (expected, actual) ->
            assertEquals(expected.first.toFloat(), actual.x * (width - 1), 2f)
            assertEquals(expected.second.toFloat(), actual.y * (height - 1), 2f)
        }

        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(sample)) }
        assertTrue(gate.ready(sample))
        gate.noteCapture()
        repeat(5) { assertFalse(gate.ready(sample)) }
    }


    @Test
    fun slowPreviewCountsOnlyNewFramesAndRearmsAfterAStall() {
        val sheet = CaptureSample.from(sample(inverted = false), width, height)
        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(sheet)) }
        repeat(3) { gate.missedFrame() }
        repeat(2) {
            assertFalse(gate.ready(sheet))
            repeat(2) { gate.missedFrame() }
        }
        assertTrue(gate.ready(sheet))
        gate.noteCapture()
        repeat(3) { gate.missedFrame() }
        repeat(5) { assertFalse(gate.ready(sheet)) }
    }

    @Test
    fun resumingRequiresFreshFramesWithoutForgettingTheCapturedSheet() {
        val sheet = CaptureSample.from(sample(inverted = false), width, height)
        val blank = CaptureSample.from(IntArray(width * height), width, height)
        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(sheet)) }
        gate.retry()
        repeat(2) { assertFalse(gate.ready(sheet)) }
        assertTrue(gate.ready(sheet))
        gate.noteCapture()
        repeat(2) { assertFalse(gate.ready(blank)) }
        gate.retry()
        assertFalse(gate.ready(blank))
        repeat(5) { assertFalse(gate.ready(sheet)) }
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
        val blank = CaptureSample.from(IntArray(width * height), width, height)
        repeat(3) { assertFalse(gate.ready(blank)) }
        assertFalse(gate.ready(sample))
        assertFalse(gate.ready(sample))
        assertTrue(gate.ready(sample))
    }

    @Test
    fun autoCaptureIgnoresMovementButRecognizesASmallPrintedRevision() {
        fun frame(shift: Int = 0, exposure: Int = 0, revised: Boolean = false): CaptureSample {
            val light = IntArray(width * height) { index ->
                val x = index % width - shift
                val y = index / width - shift
                val ink = (x in 23..49 || revised && x in 83..90 && y in 99..107) &&
                    y in 22..111 && y % 15 in 2..6 && x % 5 != 0
                val value = when {
                    x !in 12..100 || y !in 9..144 -> 45
                    ink -> 55
                    else -> 235
                }
                value + exposure
            }
            return CaptureSample.from(light, width, height)
        }
        val gate = AutoCaptureGate()
        val original = frame()
        repeat(2) { assertFalse(gate.ready(original)) }
        assertTrue(gate.ready(original))
        gate.noteCapture()
        val moved = frame(shift = 1, exposure = 3)
        repeat(5) { assertFalse(gate.ready(moved)) }
        val revision = frame(revised = true)
        repeat(2) { assertFalse(gate.ready(revision)) }
        assertTrue(gate.ready(revision))
    }

    @Test
    fun autoCaptureRecognizesAReplacementWithTheSamePrintedTemplate() =
        checkAutoCapturePageChange("capture-page-replacement.gray.gz")

    @Test
    fun autoCaptureIgnoresAStrongShadowOnTheSamePage() =
        checkAutoCapturePageChange("capture-uneven-light.gray.gz")

    @Test
    fun autoCaptureConfirmsAChangedBoardAcrossFrames() {
        val frames = captureFixture("capture-board-jitter.gray.gz", 224, 168, 5)
        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(frames.first())) }
        assertTrue(gate.ready(frames.first()))
        gate.noteCapture()

        frames.subList(1, 4).forEach { assertFalse(gate.ready(it)) }
        repeat(2) { assertFalse(gate.ready(frames.last())) }
        assertTrue(gate.ready(frames.last()))
    }

    private fun captureFixture(fixture: String, frameWidth: Int, frameHeight: Int, count: Int): List<CaptureSample> {
        val framePixels = frameWidth * frameHeight
        val recording = checkNotNull(javaClass.getResourceAsStream("/$fixture"))
        val frames = GZIPInputStream(recording).use { it.readBytes() }
        assertEquals(count * framePixels, frames.size)
        return List(count) { index ->
            val pixels = IntArray(framePixels) { frames[index * framePixels + it].toInt() and 255 }
            CaptureSample.from(pixels, frameWidth, frameHeight).also { checkNotNull(it.outline) }
        }
    }

    private fun checkAutoCapturePageChange(fixture: String) {
        val (original, samePage, replacement) = captureFixture(fixture, 112, 224, 3)
        val gate = AutoCaptureGate()
        repeat(2) { assertFalse(gate.ready(original)) }
        assertTrue(gate.ready(original))
        gate.noteCapture()

        repeat(5) { assertFalse(gate.ready(samePage)) }
        repeat(2) { assertFalse(gate.ready(replacement)) }
        assertTrue(gate.ready(replacement))
    }

    @Test
    fun autoCaptureDoesNotRepeatAPrintedSheetWithSubpixelMovement() {
        val frameWidth = 160
        val frameHeight = 224
        fun frame(motion: Double): CaptureSample {
            val light = IntArray(frameWidth * frameHeight) { index ->
                val x = index % frameWidth - motion
                val y = index / frameWidth - motion * .35
                val u = (x - (frameWidth * .20 + y * .038)) / (frameWidth * .63)
                val v = (y - (32 + x * .038)) / 169
                val row = floor(v * 16).toInt()
                val line = v * 16 - row in .10..(.25 + (row * 10 % 7) * .047)
                val printed = line && row in 0..15 && u in .09..(.52 + (row * 17 + 310) % 37 * .01) &&
                    (u * 19 + (row * 11 % 13) * .069) % 1.0 > .27
                val tone = when {
                    u !in 0.0..1.0 || v !in 0.0..1.0 -> 49
                    printed -> 47 + (u * 20).roundToInt()
                    else -> 219 + (v * 25).roundToInt()
                }
                tone + (index * 17 + index / frameWidth * 19) % 7
            }
            return CaptureSample.from(light, frameWidth, frameHeight).also { checkNotNull(it.outline) }
        }

        val gate = AutoCaptureGate()
        val original = frame(0.0)
        repeat(2) { assertFalse(gate.ready(original)) }
        assertTrue(gate.ready(original))
        gate.noteCapture()

        val moved = frame(3.2)
        repeat(5) { assertFalse(gate.ready(moved)) }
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
