package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentTest {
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
}
