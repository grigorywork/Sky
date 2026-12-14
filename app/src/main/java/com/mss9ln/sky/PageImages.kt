package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.roundToInt

internal object PageImages {
    fun isImage(file: File): Boolean {
        val bounds = PageRasterSource.bounds(file)
        return bounds.outWidth > 0 && bounds.outHeight > 0 && ImageContainer.complete(file, bounds.outMimeType)
    }

    fun render(
        file: File,
        page: Page,
        edge: Int,
        applyFilter: Boolean = false,
        whiteBackground: Boolean = applyFilter,
        pdfCache: File? = null,
        checkpoint: () -> Unit = {},
    ): Bitmap {
        checkpoint()
        val rotateWithExif = page.pdfIndex == null && page.region == Crop.Full && page.bookCurve == null
        val perspective = page.perspective
        val sourceCrop = when {
            page.pdfIndex != null || edge < HIGH_EXPORT_EDGE -> Crop.Full
            page.region != Crop.Full -> page.region
            rotateWithExif && perspective != null -> perspective.boundingCrop()
            rotateWithExif && page.spots.isEmpty() -> page.crop
            else -> Crop.Full
        }
        val croppedPhoto = if (sourceCrop == Crop.Full) null else {
            PageRasterSource.readJpegRegion(file, sourceCrop, edge, if (rotateWithExif) page.turns else 0)
        }
        var bitmap = croppedPhoto ?: page.pdfIndex?.let { index ->
            val descriptor = if (pdfCache == null) ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            else PdfPreviews.open(file, pdfCache, checkpoint)
            PageRasterSource.renderPdf(descriptor, index, edge)
        } ?: PageRasterSource.readPhoto(file, edge, if (rotateWithExif) page.turns else 0)
        try {
            checkpoint()
            if (croppedPhoto == null) bitmap = bitmap.cropTo(page.region)
            page.bookCurve?.let { bitmap = bitmap.flattenBook(it) }
            if (page.turns != 0 && !rotateWithExif) {
                val rotation = Matrix().apply { setRotate(page.turns * 90f) }
                bitmap = bitmap.replaceWith(Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, rotation, true))
            }
            if (perspective != null) {
                val frame = if (croppedPhoto != null && rotateWithExif) sourceCrop else Crop.Full
                bitmap = bitmap.warp(perspective, frame)
            }
            if (page.spots.isNotEmpty()) bitmap = bitmap.clean(page.spots)
            if (croppedPhoto == null || page.region != Crop.Full || perspective != null) bitmap = bitmap.cropTo(page.crop)
            if (applyFilter) {
                val grayscale = page.filter == PageFilter.MONO
                if (grayscale) bitmap = bitmap.replaceWith(monochrome(bitmap, whiteBackground, checkpoint))
                val matrix = filterMatrix(bitmap, if (grayscale) PageFilter.ORIGINAL else page.filter, page.tones)
                if (matrix != null || (whiteBackground && bitmap.hasAlpha())) {
                    val result = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
                    val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
                        colorFilter = matrix?.let(::ColorMatrixColorFilter)
                    }
                    Canvas(result).apply {
                        if (whiteBackground) drawColor(Color.WHITE)
                        drawBitmap(bitmap, 0f, 0f, paint)
                    }
                    bitmap = bitmap.replaceWith(result)
                }
            }
            if (page.marks.isNotEmpty()) bitmap = bitmap.markup(page)
            checkpoint()
            return bitmap
        } catch (error: Exception) {
            bitmap.recycle()
            throw error
        }
    }

    fun edges(file: File, page: Page): PageQuad? {
        val preview = render(
            file, page.copy(crop = Crop.Full, perspective = null, spots = emptyList(), marks = emptyList()), 224,
        )
        return try {
            DocumentEdges.find(sampleLight(preview, preview.width, preview.height), preview.width, preview.height)
        } finally {
            preview.recycle()
        }
    }

    fun bookCurve(file: File, page: Page): BookCurve? {
        val preview = render(
            file, page.copy(
                turns = 0, crop = Crop.Full, perspective = null, spots = emptyList(), bookCurve = null, marks = emptyList(),
            ), 240,
        )
        return try {
            BookCurvature.measure(frameLight(preview), preview.width, preview.height, page.region.left == 0f)
        } finally {
            preview.recycle()
        }
    }

    private fun Bitmap.flattenBook(curve: BookCurve): Bitmap {
        val columns = 16
        val rows = 16
        val mesh = FloatArray((columns + 1) * (rows + 1) * 2)
        var index = 0
        for (row in 0..rows) {
            val y = row.toFloat() / rows
            val taper = minOf(y * 6f, (1f - y) * 6f, 1f)
            for (column in 0..columns) {
                val x = column.toFloat() / columns
                mesh[index++] = x * width
                mesh[index++] = (y - curve.at(x) * taper) * height
            }
        }
        val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            Canvas(result).drawBitmapMesh(this, columns, rows, mesh, 0, null, 0, Paint(Paint.FILTER_BITMAP_FLAG))
        } catch (error: Exception) {
            result.recycle()
            throw error
        }
        return replaceWith(result)
    }

    private fun Bitmap.clean(spots: List<PageSpot>): Bitmap {
        val result = if (isMutable) this else copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Страница не открылась")
        val canvas = Canvas(result)
        val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        for (spot in spots) {
            brush.color = spot.color
            canvas.drawOval(
                (spot.x - spot.rx) * width, (spot.y - spot.ry) * height,
                (spot.x + spot.rx) * width, (spot.y + spot.ry) * height, brush,
            )
        }
        return replaceWith(result)
    }

    private fun Bitmap.markup(page: Page): Bitmap {
        val result = if (isMutable) this else copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Страница не открылась")
        drawPageMarks(Canvas(result), page.marks, page.crop, result.width.toFloat(), result.height.toFloat())
        return replaceWith(result)
    }

    fun frameLight(bitmap: Bitmap): IntArray = sampleLight(bitmap, bitmap.width, bitmap.height)

    fun mayBeBlurred(bitmap: Bitmap): Boolean {
        val scale = minOf(1f, 720f / maxOf(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return hasSoftDocumentEdges(sampleLight(bitmap, width, height), width, height)
    }

    private fun PageQuad.boundingCrop(): Crop {
        val points = corners
        // Keep a small margin around the contour when converting it to integer JPEG pixels.
        val margin = .006f
        return Crop(
            (points.minOf(PageCorner::x) - margin).coerceAtLeast(0f),
            (points.minOf(PageCorner::y) - margin).coerceAtLeast(0f),
            (points.maxOf(PageCorner::x) + margin).coerceAtMost(1f),
            (points.maxOf(PageCorner::y) + margin).coerceAtMost(1f),
        )
    }

    private fun Bitmap.warp(shape: PageQuad, frame: Crop): Bitmap {
        val points = shape.corners
        val widthScale = (width - 1) / (frame.right - frame.left)
        val heightScale = (height - 1) / (frame.bottom - frame.top)
        val from = FloatArray(8) { i ->
            val corner = points[i / 2]
            if (i % 2 == 0) (corner.x - frame.left) * widthScale else (corner.y - frame.top) * heightScale
        }
        fun distance(a: Int, b: Int) =
            hypot(from[a * 2] - from[b * 2], from[a * 2 + 1] - from[b * 2 + 1])
        val edge = maxOf(width, height)
        val w = ((distance(0, 1) + distance(3, 2)) / 2f).roundToInt().coerceIn(1, edge)
        val h = ((distance(0, 3) + distance(1, 2)) / 2f).roundToInt().coerceIn(1, edge)
        val to = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
        val transform = Matrix()
        if (!transform.setPolyToPoly(from, 0, to, 0, 4)) return this
        val result = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            Canvas(result).drawBitmap(this, transform, Paint(Paint.FILTER_BITMAP_FLAG))
        } catch (error: Exception) {
            result.recycle()
            throw error
        }
        return replaceWith(result)
    }

    private fun Bitmap.cropTo(region: Crop): Bitmap {
        if (region == Crop.Full) return this
        val area = region.pixelBounds(width, height)
        return replaceWith(Bitmap.createBitmap(this, area.left, area.top, area.width(), area.height()))
    }

    fun filterMatrix(bitmap: Bitmap, filter: PageFilter, tones: ToneAdjustments): FloatArray? {
        val base = if (filter != PageFilter.AUTO) filter.colorMatrix() else {
            val width = minOf(bitmap.width, 24)
            val height = minOf(bitmap.height, 24)
            filter.colorMatrix(automaticColorGain(sampleLight(bitmap, width, height)))
        }
        return tones.applyTo(base)
    }

    fun monochrome(bitmap: Bitmap, whiteBackground: Boolean, checkpoint: () -> Unit = {}): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        val sampleWidth = minOf(width, 48)
        val sampleHeight = minOf(height, 48)
        val lighting = PaperLighting.estimate(sampleLight(bitmap, sampleWidth, sampleHeight), sampleWidth, sampleHeight)
            .scale(width, height)
        val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        if (whiteBackground) output.setHasAlpha(false)
        val row = IntArray(width)
        try {
            for (y in 0 until height) {
                checkpoint()
                val paper = lighting.row(y)
                bitmap.getPixels(row, 0, width, 0, y, width, 1)
                for (x in row.indices) {
                    val pixel = row[x]
                    val alpha = Color.alpha(pixel)
                    val gray = documentGray(lightness(pixel), paper[x])
                    val tone = if (whiteBackground) ontoWhite(gray, alpha) else gray
                    row[x] = Color.argb(if (whiteBackground) 255 else alpha, tone, tone, tone)
                }
                output.setPixels(row, 0, width, 0, y, width, 1)
            }
            return output
        } catch (error: Exception) {
            output.recycle()
            throw error
        }
    }

    private fun sampleLight(bitmap: Bitmap, width: Int, height: Int): IntArray {
        val pixels = IntArray(width * height)
        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
        try {
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        } finally {
            if (scaled !== bitmap) scaled.recycle()
        }
        for (index in pixels.indices) {
            val pixel = pixels[index]
            pixels[index] = ontoWhite(lightness(pixel), Color.alpha(pixel))
        }
        return pixels
    }

    private fun lightness(pixel: Int): Int =
        (77 * Color.red(pixel) + 150 * Color.green(pixel) + 29 * Color.blue(pixel) + 128) / 256

    private fun ontoWhite(intensity: Int, alpha: Int) = (intensity * alpha + 255 * (255 - alpha)) / 255
}
