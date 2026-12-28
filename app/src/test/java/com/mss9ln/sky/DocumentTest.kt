package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTest {
    @Test
    fun undoCanDiscardOnlyTheLastReferenceToAReplacedOriginal() {
        val spread = capturedPages("book", book = true)
        val oneRetake = listOf(Page("new", id = spread.first().id), spread.last())
        assertTrue(spread.sourcesRemovedBy(oneRetake).isEmpty())
        assertEquals(setOf("new"), oneRetake.sourcesRemovedBy(spread))
        val bothRetaken = listOf(oneRetake.first(), Page("other", id = spread.last().id))
        assertEquals(setOf("book"), oneRetake.sourcesRemovedBy(bothRetaken))
        val pdf = listOf(Page("pdf", pdfIndex = 0), Page("pdf", pdfIndex = 1))
        assertTrue(pdf.sourcesRemovedBy(pdf.take(1)).isEmpty())
    }

    @Test
    fun rotatingCroppedPageKeepsTheSameContent() {
        val source = Page("scan", crop = Crop(.12f, .22f, .73f, .91f))
        val rotated = source.rotate()
        assertEquals(1, rotated.turns)
        assertEquals(.09f, rotated.crop.left, .0001f)
        assertEquals(.12f, rotated.crop.top, .0001f)
        assertEquals(.78f, rotated.crop.right, .0001f)
        assertEquals(.73f, rotated.crop.bottom, .0001f)
        val restored = rotated.rotate().rotate().rotate()
        assertEquals(0, restored.turns)
        assertEquals(source.crop.left, restored.crop.left, .0001f)
        assertEquals(source.crop.top, restored.crop.top, .0001f)
        assertEquals(source.crop.right, restored.crop.right, .0001f)
        assertEquals(source.crop.bottom, restored.crop.bottom, .0001f)
        assertEquals(source.id, restored.id)
    }

    @Test
    fun rotatingPdfPreservesTextAndCropOrFilterRequiresRasterExport() {
        val page = Page("source", pdfIndex = 0)
        assertTrue(page.preservesPdf)
        assertTrue(page.rotate().preservesPdf)
        assertFalse(page.copy(crop = Crop(right = .8f)).preservesPdf)
        assertFalse(page.copy(filter = PageFilter.GRAY).preservesPdf)
        assertFalse(Page("photo").preservesPdf)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyCropIsRejected() {
        Crop(left = .5f, right = .5f)
    }

    @Test
    fun bookShotHasTwoIndependentPagesAndOneOriginal() {
        val (left, right) = capturedPages("capture.jpg", book = true)
        assertEquals("capture.jpg", left.source)
        assertEquals(left.source, right.source)
        assertFalse(left.id == right.id)
        assertEquals(Crop(right = .5f), left.region)
        assertEquals(Crop(left = .5f), right.region)
        assertEquals(Crop.Full, right.crop)
        assertEquals(left.region, left.copy(crop = Crop(top = .2f)).rotate().region)
        assertEquals(0, right.turns)
        assertEquals(Crop.Full, capturedPages("capture.jpg", book = false).single().region)
    }

    @Test
    fun anOriginalPhotoStreamRequiresTheFullPhotoToAppearInThePdf() {
        val full = Page("full").rotate()
        val spread = capturedPages("spread", book = true).map(Page::rotate)
        val loneHalf = capturedPages("lone-half", book = true).first()
        val (left, right) = capturedPages("partly-edited", book = true)
        val cropped = Page("cropped", crop = Crop(.1f, .1f, .9f, .9f))
        val mark = PageMark(MarkTool.LINE, PageCorner(.2f, .2f), PageCorner(.7f, .7f))
        val marked = Page("marked", marks = listOf(mark))
        val pages = listOf(full, loneHalf, left, right.copy(filter = PageFilter.GRAY), cropped, marked) + spread

        assertEquals(setOf(full.source, spread.first().source), completePhotoSources(pages))
    }

    @Test
    fun insertionPreservesTheExistingOrderAndKeepsEachBatchTogether() {
        val first = Page("first.pdf", pdfIndex = 0)
        val last = first.copy(id = "last", pdfIndex = 1)
        val existing = listOf(first, last)
        val spread = capturedPages("spread.jpg", book = true)
        val photo = Page("inserted.jpg")
        val withSpread = existing.withPagesAfter(first.id, spread)
        assertEquals(listOf(first) + spread + last, withSpread)
        assertEquals(listOf(first) + spread + listOf(photo, last), withSpread.withPagesAfter(spread.last().id, listOf(photo)))
        assertEquals(existing + photo, existing.withPagesAfter("missing", listOf(photo)))
    }
}
