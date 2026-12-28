package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraCatalogTest {
    @Test
    fun cannotRestartCameraDuringRetryExposureOrWhileSaving() {
        assertTrue(canRecoverCamera(ready = false, shotPending = false, canSwitchDraft = true))
        // A recoverable JPEG error returns the preview to ready. The next shot takes ownership
        // immediately, before Camera2 posts ready=false, then hands it to the document writer.
        assertFalse(canRecoverCamera(ready = true, shotPending = false, canSwitchDraft = true))
        assertFalse(canRecoverCamera(ready = true, shotPending = true, canSwitchDraft = true))
        assertFalse(canRecoverCamera(ready = false, shotPending = true, canSwitchDraft = true))
        assertFalse(canRecoverCamera(ready = false, shotPending = false, canSwitchDraft = false))
    }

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
    fun rejectedTwelveMegapixelStreamFallsBackToEightBeforeVideoAndVga() {
        val full = 4_032 to 3_024
        val medium = 3_264 to 2_448
        val hd = 1_920 to 1_080
        val vga = 640 to 480
        val sizes = listOf(vga, full, medium, full, hd)
        assertEquals(listOf(full, medium, hd, vga), preferredCaptureSizes(sizes, ::pixels))
    }

    @Test
    fun slowJpegStreamOnlyLeadsWhenItImprovesDetailWithinTheLimit() {
        val large = 8_192 to 6_144
        val high = 4_208 to 3_120
        val normal = 4_032 to 3_024
        val hd = 1_920 to 1_080
        val slow = listOf(large, high, normal, high)
        assertEquals(listOf(high, normal, hd), preferredCaptureSizes(listOf(normal, hd), ::pixels, slow))
        assertEquals(listOf(high, hd), preferredCaptureSizes(listOf(hd), ::pixels, slow))
        assertEquals(listOf(high), preferredCaptureSizes(emptyList(), ::pixels, slow))
        assertEquals(listOf(high), preferredCaptureSizes(listOf(high), ::pixels, slow))
        assertEquals(listOf(normal), preferredCaptureSizes(listOf(normal), ::pixels, listOf(large, hd)))
    }

    @Test
    fun limitsConfigurationAttemptsEvenWithManyAdvertisedSizes() {
        val high = 4_208 to 3_120
        val normal = 4_096 to 3_072
        val compatible = 4_032 to 3_024
        val medium = 3_840 to 2_160
        val small = 2_304 to 1_728
        val regular = listOf(
            normal, compatible, 4_000 to 3_000, medium, 3_264 to 2_448,
            small, 1_920 to 1_080, 1_280 to 960, 640 to 480,
        )
        val expected = listOf(high, normal, compatible, medium, small)
        assertEquals(expected, preferredCaptureSizes(regular, ::pixels, listOf(high)))
        assertEquals(expected, preferredCaptureSizes(regular.reversed(), ::pixels, listOf(high)))
    }

    @Test
    fun usesTheSmallestAvailableOutputWhenAllOutputsExceedThePreferredSize() {
        val smallest = 5_184 to 3_888
        val largest = 8_192 to 6_144

        assertEquals(listOf(smallest), preferredCaptureSizes(listOf(largest, smallest), ::pixels))
        assertTrue(preferredCaptureSizes(emptyList(), ::pixels).isEmpty())
        assertTrue(preferredCaptureSizes(listOf(largest, 0 to 480), ::pixels, listOf(smallest)).isEmpty())
    }

    @Test
    fun physicalYuvFallbackKeepsDetailAndUsesEvenDimensions() {
        val vga = 640 to 480
        val hd = 1_920 to 1_080
        val matching = 1_600 to 1_200
        val invalid = listOf(4_032 to 3_024, 2_001 to 1_500, 2_000 to 1_501, 0 to 480, -2 to -2)
        fun select(sizes: List<Pair<Int, Int>>, aspect: Float? = 4f / 3) =
            preferredYuvSize(invalid + sizes, aspect, { it.first }, { it.second })
        assertEquals(hd, select(listOf(vga, hd)))
        assertEquals(matching, select(listOf(vga, matching, hd)))
        assertEquals(hd, select(listOf(vga, matching, hd), aspect = null))
        assertEquals(vga, select(listOf(vga)))
        assertEquals(null, select(emptyList()))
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
