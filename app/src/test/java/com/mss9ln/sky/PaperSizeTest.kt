package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperSizeTest {
    @Test
    fun paperSizesUsePhysicalIsoDimensionsInPdfPoints() {
        val a4 = PaperSize.A4.points(landscape = false)
        assertEquals(595.276f, a4.width, .001f)
        assertEquals(841.89f, a4.height, .001f)
        val a0 = PaperSize.A0.points(landscape = true)
        assertEquals(3370.394f, a0.width, .001f)
        assertEquals(2383.937f, a0.height, .001f)
        assertTrue(PaperSize.entries.zipWithNext().all { (smaller, larger) ->
            smaller.points(false).height < larger.points(false).height
        })
    }

    @Test
    fun fittingKeepsProportionsAndCentersNarrowContent() {
        val landscape = PaperSize.A3.points(landscape = true)
        val placement = landscape.fit(1200f, 900f)
        assertEquals(0f, placement.y, .001f)
        assertEquals(landscape.height, 900f * placement.scale, .001f)
        assertEquals(landscape.width, 1200f * placement.scale + 2f * placement.x, .001f)
        assertTrue(placement.x > 0)
    }

    @Test
    fun oldDraftsCanOmitPaperSize() {
        assertNull(PaperSize.stored(""))
        assertNull(PaperSize.stored(null))
        assertEquals(PaperSize.A2, PaperSize.stored("A2"))
        assertTrue(Page("pdf", pdfIndex = 0, paperSize = PaperSize.A3).preservesPdf)
    }
}
