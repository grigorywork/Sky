package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCatalogTest {
    @Test
    fun limitsPreviewBandwidthWithoutChangingTheStillOrItsAspect() {
        val small = 640 to 480
        val large = 1280 to 960
        val full = 1920 to 1080
        val huge = 4096 to 3072
        val options = listOf(huge, full, large, small)
        fun select(edge: Int, sizes: List<Pair<Int, Int>> = options) =
            preferredPreview(sizes, 4f / 3, edge, { it.first }, { it.second })
        assertEquals(small, select(640))
        assertEquals(large, select(850))
        assertEquals(large, select(2400))
        assertEquals(huge, select(640, listOf(huge)))
        assertEquals(null, select(640, emptyList()))
        assertEquals(huge, preferredCaptureSizes(options, ::pixels).first())
    }

    @Test
    fun keepsCommonBinnedCameraResolutionsAheadOfLowerResolutionOutputs() {
        val largeSensor = 8_192 to 6_144
        val standard = 4_096 to 3_072
        val thirteenMp = 4_160 to 3_120
        val lower = 3_264 to 2_448

        assertEquals(listOf(standard, lower), preferredCaptureSizes(listOf(largeSensor, lower, standard), ::pixels))
        assertEquals(listOf(thirteenMp, lower), preferredCaptureSizes(listOf(thirteenMp, standard, lower, largeSensor), ::pixels))
        assertEquals(listOf(standard), preferredCaptureSizes(listOf(largeSensor, standard), ::pixels))
    }

    @Test
    fun prefersFullThirteenMegapixelsOverVideoResolution() {
        val still = 4_208 to 3_120
        val hd = 1_920 to 1_080
        assertEquals(listOf(still, hd), preferredCaptureSizes(listOf(hd, still), ::pixels))
    }

    @Test
    fun usesTheSmallestAvailableOutputWhenAllOutputsExceedThePreferredSize() {
        val smallest = 5_184 to 3_888
        val largest = 8_192 to 6_144

        assertEquals(listOf(smallest), preferredCaptureSizes(listOf(largest, smallest), ::pixels))
        assertTrue(preferredCaptureSizes(emptyList(), ::pixels).isEmpty())
    }

    @Test
    fun keepsWideAndTelephotoNamesEvenWhenTheyFocusClose() {
        assertFalse(looksLikeMacro(0.65f, 20f, 8f))
        assertFalse(looksLikeMacro(3f, 20f, 8f))
    }

    @Test
    fun describesCloseFocusNearTheMainFocalLength() {
        assertTrue(looksLikeMacro(1.1f, 20f, 8f))
        assertFalse(looksLikeMacro(1.1f, 10f, 8f))
        assertFalse(looksLikeMacro(1.1f, null, null))
    }

    private fun pixels(size: Pair<Int, Int>) = size.first.toLong() * size.second
}
