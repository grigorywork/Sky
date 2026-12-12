package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PageMarkupTest {
    @Test
    fun arrowRotatesWithThePageWithoutRasterizingNativeText() {
        val original = PageMark(MarkTool.ARROW, PageCorner(.25f, .2f), PageCorner(.7f, .65f))
        val page = Page("document", pdfIndex = 0, marks = listOf(original))
        assertTrue(page.preservesPdf)
        val turned = page.rotate().marks.single()
        assertEquals(.8f, turned.start.x, .00001f)
        assertEquals(.25f, turned.start.y, .00001f)
        assertEquals(.35f, turned.end.x, .00001f)
        assertEquals(.7f, turned.end.y, .00001f)
        val shape = turned.geometry({ MarkPoint(it.x * 300f, it.y * 500f) }, 300f)
        assertEquals(3, (shape as MarkShape.Segments).lines.size)
    }

    @Test
    fun pdfCoordinatesRespectCropOffsetAndPageRotation() {
        val bounds = PaperBounds(400f, 600f)
        val topLeft = PageCorner(0f, 0f)
        val bottomRight = PageCorner(1f, 1f)
        assertEquals(MarkPoint(10f, 620f), pdfMarkPoint(topLeft, 0, bounds, 10f, 20f))
        assertEquals(MarkPoint(10f, 20f), pdfMarkPoint(topLeft, 90, bounds, 10f, 20f))
        assertEquals(MarkPoint(410f, 20f), pdfMarkPoint(topLeft, 180, bounds, 10f, 20f))
        assertEquals(MarkPoint(10f, 20f), pdfMarkPoint(bottomRight, 270, bounds, 10f, 20f))
    }

    @Test
    fun namingTemplateCanSuggestDateAndSequence() {
        val day = LocalDate.of(2026, 12, 12)
        assertEquals("Sky", PdfNameTemplate.SKY.stem(day, 7))
        assertEquals("Sky-2026-12-12", PdfNameTemplate.DATE.stem(day, 7))
        assertEquals("Sky-2026-12-12-007", PdfNameTemplate.NUMBERED.stem(day, 7))
    }
}
