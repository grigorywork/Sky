package com.mss9ln.sky

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.util.Matrix

internal fun writePdfPageNumber(document: PDDocument, page: PDPage, number: Int) {
    val crop = page.cropBox
    val bounds = PaperBounds(crop.width, crop.height)
    val rotation = page.rotation
    val sideways = rotation % 180 != 0
    val width = if (sideways) bounds.height else bounds.width
    val height = if (sideways) bounds.width else bounds.height
    if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return

    val unit = page.userUnit.takeIf { it.isFinite() } ?: 1f
    val footer = minOf(22f / unit, height * .18f)
    fun point(x: Float, y: Float) = pdfMarkPoint(
        PageCorner(x / width, 1f - y / height), rotation, bounds, crop.lowerLeftX, crop.lowerLeftY,
    )

    val origin = point(0f, 0f)
    val right = point(width, 0f)
    val top = point(0f, height)
    val scale = 1f - footer / height
    val initial = point(width * (1f - scale) / 2f, footer)
    // Reserve the footer by fitting the entire visible source, including vector text and marks.
    PDPageContentStream(document, page, PDPageContentStream.AppendMode.PREPEND, true).use { stream ->
        stream.transform(Matrix(scale, 0f, 0f, scale, initial.x - scale * origin.x, initial.y - scale * origin.y))
        stream.addRect(crop.lowerLeftX, crop.lowerLeftY, bounds.width, bounds.height)
        stream.clip()
    }

    val font = PDType1Font.HELVETICA
    val label = number.toString()
    val labelWidth = font.getStringWidth(label) / 1000f
    val size = minOf(8.5f / unit, footer * .45f, width * .8f / labelWidth)
    val start = point((width - labelWidth * size) / 2f, (footer - size * .72f) / 2f)
    PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
        stream.beginText()
        stream.setFont(font, size)
        stream.setTextMatrix(Matrix(
            (right.x - origin.x) / width, (right.y - origin.y) / width,
            (top.x - origin.x) / height, (top.y - origin.y) / height,
            start.x, start.y,
        ))
        stream.showText(label)
        stream.endText()
    }
}
