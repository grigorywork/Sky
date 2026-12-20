package com.mss9ln.sky

import android.graphics.RectF
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import kotlin.math.roundToInt

internal class PdfOriginalJpegs(private val output: PDDocument, pages: List<Page>) {
    // A clipped image stream still contains the entire photograph.
    private val completeSources = completePhotoSources(pages)
    private val originals = mutableMapOf<File, PDImageXObject?>()

    fun write(
        source: File,
        edit: Page,
        options: ExportOptions,
        text: TextLayer?,
        checkpoint: () -> Unit,
    ): PDPage? {
        if (options.edge < HIGH_EXPORT_EDGE || edit.pdfIndex != null || edit.hasPixelEdits || edit.source !in completeSources) return null
        if (!originals.containsKey(source)) originals[source] = embed(source)
        val jpeg = originals[source] ?: return null
        val width = jpeg.width.toFloat()
        val height = jpeg.height.toFloat()
        val transform = PageRasterSource.photoTransform(source, edit.turns)
        val upright = RectF(0f, 0f, width, height).apply { transform.mapRect(this) }
        val crop = edit.rasterCropAtSource().pixelBounds(upright.width().roundToInt(), upright.height().roundToInt())
        val paper = (edit.paperSize ?: options.paperSize).points(crop.width() > crop.height())
        val fit = paper.fit(crop.width().toFloat(), crop.height().toFloat())
        val visible = PaperBounds(crop.width() * fit.scale, crop.height() * fit.scale)
        // PDF image coordinates run upward from the bottom-left; photo coordinates run down from the top-left.
        val corners = floatArrayOf(0f, height, width, height, 0f, 0f)
        transform.mapPoints(corners)
        val placement = Matrix(
            (corners[2] - corners[0]) * fit.scale,
            (corners[1] - corners[3]) * fit.scale,
            (corners[4] - corners[0]) * fit.scale,
            (corners[1] - corners[5]) * fit.scale,
            fit.x + (corners[0] - upright.left - crop.left) * fit.scale,
            fit.y + (crop.bottom + upright.top - corners[1]) * fit.scale,
        )
        val page = PDPage(PDRectangle(paper.width, paper.height))
        output.addPage(page)
        PDPageContentStream(output, page).use { stream ->
            stream.saveGraphicsState()
            stream.addRect(fit.x, fit.y, visible.width, visible.height)
            stream.clip()
            stream.drawImage(jpeg, placement)
            stream.restoreGraphicsState()
            if (text != null) {
                val image = PageImages.render(
                    source, edit.copy(marks = emptyList()), options.edge, applyFilter = true, checkpoint = checkpoint,
                )
                try {
                    text.write(stream, image, paper.fit(image.width.toFloat(), image.height.toFloat()))
                } finally {
                    image.recycle()
                }
            }
        }
        writePageMarks(output, page, edit.marks, visible, fit.x, fit.y)
        return page
    }

    private fun embed(file: File): PDImageXObject? {
        val bounds = PageRasterSource.bounds(file)
        if (bounds.outMimeType != "image/jpeg" || bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outColorSpace?.isSrgb == false
        ) return null
        val color = when (JpegContainer.components(file)) {
            1 -> PDDeviceGray.INSTANCE
            3 -> PDDeviceRGB.INSTANCE
            else -> return null
        }
        return file.inputStream().buffered().use { original ->
            PDImageXObject(output, original, COSName.DCT_DECODE, bounds.outWidth, bounds.outHeight, 8, color)
        }
    }
}
