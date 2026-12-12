package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageTonesTest {
    @Test
    fun smallShadowStaysGrayAndBlackInkRemainsDark() {
        val shadow = documentGray(145, 215f)
        val ink = documentGray(35, 155f)
        assertTrue(shadow in 150..230)
        assertTrue(ink < 75)
        assertEquals(0, documentGray(0, 155f))
        assertEquals(255, documentGray(255, 215f))
    }

    @Test
    fun shadowedPaperIsLiftedWithoutErasingFaintWriting() {
        val width = 48
        val height = 48
        val samples = IntArray(width * height) { index ->
            val paper = if (index % width < 24) 152 else 236
            if (index / width % 6 == 2) paper - 35 else paper
        }
        val lighting = PaperLighting.estimate(samples, width, height)
        val shadowPaper = lighting.at(5, 16, width, height)
        val brightPaper = lighting.at(42, 16, width, height)
        assertEquals(152f, shadowPaper, 0f)
        assertEquals(236f, brightPaper, 0f)
        assertTrue(lighting.at(24, 16, width, height) in shadowPaper..brightPaper)
        val recoveredPaper = documentGray(152, shadowPaper)
        assertTrue(recoveredPaper > 235)
        assertTrue(recoveredPaper - documentGray(117, shadowPaper) >= 38)
    }

    @Test
    fun monochromeProgressesSmoothlyInsteadOfCuttingAtOneGrayLevel() {
        val aroundOldThreshold = (150..160).map { documentGray(it, 225f) }
        assertTrue(aroundOldThreshold.zipWithNext().all { (first, next) -> next - first in 0..2 })
        assertTrue(aroundOldThreshold.distinct().size >= 9)
    }

    @Test
    fun automaticColorUsesBoundedExposureWithoutAGlobalBlackPoint() {
        val bright = IntArray(100) { if (it < 3) 141 else 252 }
        assertEquals(1f, automaticColorGain(bright), 0f)
        val dark = IntArray(100) { if (it < 3) 82 else 150 }
        val gain = automaticColorGain(dark)
        assertEquals(1.2f, gain, .0001f)
        val matrix = checkNotNull(PageFilter.AUTO.colorMatrix(gain))
        assertTrue(listOf(4, 9, 14).all { matrix[it] == 0f })
    }
}
