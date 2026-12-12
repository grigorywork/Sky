package com.mss9ln.sky

import android.graphics.RectF
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationUnknown
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.util.Matrix

/** Makes the visible appearance available to PDF renderers that omit annotations. */
internal fun bakePdfAppearances(document: PDDocument, page: PDPage): Boolean {
    val appearances = page.annotations.mapNotNull { annotation ->
        if (annotation.isHidden || annotation.isNoView || (annotation.isInvisible && annotation is PDAnnotationUnknown)) {
            return@mapNotNull null
        }
        val rect = annotation.rectangle ?: return@mapNotNull null
        if (rect.width <= 0f || rect.height <= 0f) return@mapNotNull null
        val form = annotation.normalAppearanceStream ?: run {
            annotation.constructAppearances(document)
            annotation.normalAppearanceStream
        } ?: return@mapNotNull null
        val box = form.bBox ?: return@mapNotNull null
        val bounds = RectF()
        box.transform(form.matrix).computeBounds(bounds, true)
        if (bounds.isEmpty) return@mapNotNull null
        PdfAppearance(form, rect, bounds, annotation.isNoRotate, annotation.optionalContent)
    }
    if (appearances.isEmpty()) return false
    PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
        appearances.forEach { it.draw(stream, page.rotation) }
    }
    page.annotations = emptyList()
    return true
}

private data class PdfAppearance(
    val form: PDAppearanceStream,
    val rectangle: PDRectangle,
    val bounds: RectF,
    val fixedOrientation: Boolean,
    val optionalContent: PDPropertyList?,
) {
    fun draw(stream: PDPageContentStream, rotation: Int) {
        val scaleX = rectangle.width / bounds.width()
        val scaleY = rectangle.height / bounds.height()
        stream.saveGraphicsState()
        optionalContent?.let { stream.beginMarkedContent(COSName.OC, it) }
        if (fixedOrientation && rotation != 0) {
            val x = rectangle.lowerLeftX
            val y = rectangle.upperRightY
            stream.transform(Matrix.getTranslateInstance(x, y))
            stream.transform(Matrix.getRotateInstance(Math.toRadians(rotation.toDouble()), 0f, 0f))
            stream.transform(Matrix.getTranslateInstance(-x, -y))
        }
        stream.transform(Matrix(
            scaleX, 0f, 0f, scaleY,
            rectangle.lowerLeftX - scaleX * bounds.left,
            rectangle.lowerLeftY - scaleY * bounds.top,
        ))
        stream.drawForm(form)
        if (optionalContent != null) stream.endMarkedContent()
        stream.restoreGraphicsState()
    }
}
