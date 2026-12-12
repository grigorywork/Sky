package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PdfNameTest {
    @Test
    fun userCanNamePdfWithOrWithoutTheExtension() {
        assertEquals("Сверка 12.12.pdf", pdfFileName(" Сверка 12.12 "))
        assertEquals("Скан.pdf", pdfFileName("Скан.PDF"))
    }

    @Test
    fun unsafePathsAndEmptyNamesAreRejected() {
        for (input in listOf("", " .pdf ", "../Sky", "x\\Sky", "x\ny", "a?", "я".repeat(90))) {
            assertNull(input, pdfFileName(input))
        }
    }
}
