package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorMotionTest {
    @Test
    fun tappingAPartiallyVisibleThumbnailRevealsOnlyItsHiddenEdge() {
        assertEquals(5, thumbnailScrollDelta(261, 64, 0, 320))
        assertEquals(-8, thumbnailScrollDelta(-8, 64, 0, 320))
        assertEquals(0, thumbnailScrollDelta(256, 64, 0, 320))
        assertEquals(0, thumbnailScrollDelta(-4, 64, -8, 312))
        assertEquals(0, thumbnailScrollDelta(-8, 64, 0, 56))
    }

    @Test
    fun onceRevealedTheSamePageDoesNotNudgeTheStripAgain() {
        for (start in listOf(-16, 0, 12)) {
            for (width in listOf(64, 165, 310)) {
                val end = start + width
                for (offset in start - 63 until end) {
                    val delta = thumbnailScrollDelta(offset, 64, start, end)
                    val next = offset - delta
                    assertTrue(next >= start && next + 64 <= end)
                    assertEquals(0, thumbnailScrollDelta(next, 64, start, end))
                }
            }
        }
    }

    @Test
    fun reversingABlendUsesOnlyTheDistanceAlreadyTravelled() {
        assertEquals(PAGE_MOTION_MS, pageBlendDuration(254f / 255f, returning = false))
        assertEquals(PAGE_MOTION_MS, pageBlendDuration(0f, returning = true))
        assertTrue(pageBlendDuration(.95f, returning = true) < PAGE_MOTION_MS / 10)
        assertTrue(pageBlendDuration(.05f, returning = false) < PAGE_MOTION_MS / 10)
        val returning = (0..255).map { pageBlendDuration(it / 255f, returning = true) }
        assertTrue(returning.zipWithNext().all { (first, second) -> first >= second })
    }
}
