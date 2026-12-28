package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class PageEditSessionTest {
    private val mark = PageMark(MarkTool.LINE, PageCorner(.1f, .2f), PageCorner(.6f, .7f))
    private val spot = PageSpot(.5f, .6f, .02f, .03f, -1)
    private val page = Page("scan.jpg", marks = listOf(mark), spots = listOf(spot))

    @Test
    fun rejectsAnotherDraftRetakeOrChangedPageEvenWhenTheIdMatches() {
        val session = PageEditSession.Markup("a", page)
        assertTrue(session.matches("a", page))
        assertFalse(session.matches("b", page))
        assertFalse(session.matches("a", null))
        assertFalse(session.matches("a", page.copy(source = "retake.jpg")))
        assertFalse(session.matches("a", page.rotate()))
        assertFalse(session.matches("a", page.copy(id = "another-page")))
    }

    @Test
    fun cleanupAndMarksStayLocalUntilAppliedAndDoNotAffectOtherEdits() {
        val cleanup = PageEditSession.Cleanup("a", page)
        cleanup.spots = emptyList()
        assertEquals(page.copy(spots = emptyList()), cleanup.result())
        assertEquals(listOf(spot), PageEditSession.Cleanup("a", page).spots)

        val markup = PageEditSession.Markup("a", page)
        markup.tool = MarkTool.ARROW
        val arrow = mark.copy(tool = markup.tool)
        markup.marks = markup.marks + arrow
        assertEquals(page.copy(marks = listOf(mark, arrow)), markup.result())
        assertEquals(listOf(mark), PageEditSession.Markup("a", page).marks)
    }

    @Test
    fun openingLargeMarkupUsesTheExistingList() {
        val many = List(60_000) { mark }
        val session = PageEditSession.Markup("a", page.copy(marks = many))
        assertSame(many, session.marks)
        assertSame(many, session.result().marks)
    }

    @Test
    fun tonePreviewAndFinalPageUseSameRoundedValues() {
        val original = page.copy(tones = ToneAdjustments(10, -5))
        val session = PageEditSession.Tones("a", original)
        assertEquals(original, session.result())
        session.brightness = -17.8f
        session.contrast = 26.4f
        assertEquals(page.copy(tones = ToneAdjustments(-18, 26)), session.result())
        assertEquals(ToneAdjustments(10, -5), original.tones)
    }
}
