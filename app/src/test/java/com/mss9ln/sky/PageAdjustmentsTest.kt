package com.mss9ln.sky

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

class PageAdjustmentsTest {
    @Test
    fun brightnessAndContrastPreserveAlphaAndKeepNeutralPagesUntouched() {
        assertNull(ToneAdjustments.Neutral.applyTo(null))
        val mono = checkNotNull(PageFilter.GRAY.colorMatrix())
        val adjusted = checkNotNull(ToneAdjustments(15, 20).applyTo(mono))
        assertArrayEquals(mono.copyOfRange(15, 20), adjusted.copyOfRange(15, 20), 0f)
        assertEquals(.299f * 1.2f, adjusted[0], .0001f)
        assertEquals(16.5f - .2f * 128f, adjusted[4], .0001f)
    }

    @Test
    fun successiveSliderValuesCanReuseTheAutomaticColorMatrix() {
        val automatic = checkNotNull(PageFilter.AUTO.colorMatrix(1.15f))
        val original = automatic.copyOf()
        ToneAdjustments(25, 30).applyTo(automatic)
        val later = checkNotNull(ToneAdjustments(-12, -20).applyTo(automatic))

        assertArrayEquals(original, automatic, 0f)
        assertArrayEquals(ToneAdjustments(-12, -20).applyTo(original), later, 0f)
    }

    @Test
    fun turningPageRotatesCleanupPointsAndTheirBrushDimensions() {
        val spot = PageSpot(.2f, .35f, .02f, .03f, -1)
        val page = Page("scan", pdfIndex = 0, spots = listOf(spot))
        val turned = page.rotate().spots.single()
        assertEquals(.65f, turned.x, .0001f)
        assertEquals(.2f, turned.y, .0001f)
        assertEquals(.03f, turned.rx, 0f)
        assertEquals(.02f, turned.ry, 0f)
        assertFalse(page.preservesPdf)
        assertTrue(page.copy(spots = emptyList()).preservesPdf)
    }

    @Test
    fun bookDewarpMeasuresCurvatureAcrossPrintedLines() {
        val width = 128
        val height = 226
        val textRows = listOf(31, 47, 64, 86, 102, 120, 139, 155, 175, 194)
        val photo = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            val displacement = (20.0 * x * x / (width * width)).roundToInt()
            val ink = textRows.any { line -> abs(y - displacement - line) <= 1 }
            if (ink && (x + y) % 9 != 0) 48 else 232 - x / 8
        }
        val curve = checkNotNull(BookCurvature.measure(photo, width, height, leftPage = true))
        assertTrue(curve.at(.92f) - curve.at(.12f) in .045f.. .12f)
        assertNull(BookCurvature.measure(IntArray(width * height) { 226 }, width, height, leftPage = true))
    }
}
