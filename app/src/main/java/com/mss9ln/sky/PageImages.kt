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
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object PageImages {
    fun isImage(file: File): Boolean {
        val bounds = PageRasterSource.bounds(file)
        val type = bounds.outMimeType
        return bounds.outWidth > 0 && bounds.outHeight > 0 && ImageContainer.complete(file, type) &&
            (!ImageContainer.isIsoImage(type) || PageRasterSource.canReadPreview(file, bounds))
    }

    fun render(
        file: File,
        page: Page,
        edge: Int,
        applyFilter: Boolean = false,
        whiteBackground: Boolean = applyFilter,
        pdfCache: File? = null,
        detailedPreview: Boolean = false,
        checkpoint: () -> Unit = {},
    ): Bitmap {
        checkpoint()
        val perspective = page.perspective
        val rectangular = perspective == null && page.bookCurve == null
        // Keep enough pixels for the visible part of a cropped thumbnail.
        val cropped = perspective != null || page.region != Crop.Full || page.crop != Crop.Full
        val detailed = edge >= NORMAL_EXPORT_EDGE || (detailedPreview && cropped)
        val directCrop = detailed && rectangular
        val rotateAtSource = directCrop || (page.region == Crop.Full && page.bookCurve == null && (detailed || page.pdfIndex == null))
        val sourceTurns = if (rotateAtSource) page.turns else 0
        val sourceCrop = when {
            !detailed -> Crop.Full
            directCrop -> page.rasterCropAtSource()
            page.region != Crop.Full -> page.region
            perspective != null && rotateAtSource -> perspective.boundingCrop()
            else -> Crop.Full
        }
        val perspectiveFrame = if (page.region == Crop.Full) sourceCrop else Crop.Full
        val workingEdge: ((Int, Int) -> Int)? = if (detailed && !directCrop) {
            { width, height ->
                val target = neededEdge(width, height, edge, page, perspectiveFrame, if (rotateAtSource) 0 else page.turns)
                if (detailedPreview && edge < NORMAL_EXPORT_EDGE) minOf(target, edge * 3) else target
            }
        } else null
        var bitmap = if (page.pdfIndex != null) {
            val preview = pdfCache?.let { PdfPreviews.open(file, page.pdfIndex, it, checkpoint) }
            val descriptor = preview?.descriptor ?: ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            val index = preview?.pageIndex ?: page.pdfIndex
            PageRasterSource.renderPdf(descriptor, index, edge, sourceCrop, sourceTurns, workingEdge)
        } else if (detailed) {
            PageRasterSource.readDetailedPhoto(file, edge, sourceCrop, sourceTurns, workingEdge, checkpoint)
        } else {
            PageRasterSource.readPhoto(file, edge, sourceTurns)
        }
        try {
            checkpoint()
            if (!detailed) bitmap = bitmap.cropTo(page.region)
            page.bookCurve?.let { bitmap = bitmap.flattenBook(it) }
            if (page.turns != 0 && !rotateAtSource) {
                val rotation = Matrix().apply { setRotate(page.turns * 90f) }
                bitmap = bitmap.replaceWith(Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, rotation, true))
            }
            if (perspective != null) {
                bitmap = bitmap.warp(perspective, perspectiveFrame, page.crop, page.spots)
            } else {
                if (page.spots.isNotEmpty()) bitmap = bitmap.clean(page.spots, if (directCrop) page.crop else Crop.Full)
                if (!directCrop) bitmap = bitmap.cropTo(page.crop)
            }
            if (detailed) bitmap = bitmap.fitRaster(edge)
            if (applyFilter) {
                val grayscale = page.filter == PageFilter.MONO
                if (grayscale) bitmap = bitmap.replaceWith(monochrome(bitmap, whiteBackground, checkpoint))
                val matrix = page.tones.applyTo(filterBaseMatrix(bitmap, if (grayscale) PageFilter.ORIGINAL else page.filter))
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
            edges(preview)
        } finally {
            preview.recycle()
        }
    }

    fun edges(preview: Bitmap): PageQuad? {
        val scale = minOf(1f, 224f / maxOf(preview.width, preview.height))
        val width = (preview.width * scale).roundToInt().coerceAtLeast(1)
        val height = (preview.height * scale).roundToInt().coerceAtLeast(1)
        return DocumentEdges.find(sampleLight(preview, width, height), width, height)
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

    private fun Bitmap.clean(spots: List<PageSpot>, frame: Crop): Bitmap {
        val result = if (isMutable) this else copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Страница не открылась")
        Canvas(result).drawCleanupSpots(spots, frame)
        return replaceWith(result)
    }

    private fun Canvas.drawCleanupSpots(spots: List<PageSpot>, frame: Crop) {
        val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        val scaleX = width / (frame.right - frame.left)
        val scaleY = height / (frame.bottom - frame.top)
        for (spot in spots) {
            brush.color = spot.color
            drawOval(
                (spot.x - spot.rx - frame.left) * scaleX, (spot.y - spot.ry - frame.top) * scaleY,
                (spot.x + spot.rx - frame.left) * scaleX, (spot.y + spot.ry - frame.top) * scaleY, brush,
            )
        }
    }

    private fun Bitmap.markup(page: Page): Bitmap {
        val result = if (isMutable) this else copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IOException("Страница не открылась")
        drawPageMarks(Canvas(result), page.marks, page.crop, result.width.toFloat(), result.height.toFloat())
        return replaceWith(result)
    }

    fun frameLight(bitmap: Bitmap, pixels: IntArray = IntArray(bitmap.width * bitmap.height)): IntArray =
        sampleLight(bitmap, bitmap.width, bitmap.height, pixels)

    fun mayBeBlurred(bitmap: Bitmap): Boolean {
        val scale = minOf(1f, 720f / maxOf(bitmap.width, bitmap.height))
        val width = (bitmap.width * scale).roundToInt().coerceAtLeast(1)
        val height = (bitmap.height * scale).roundToInt().coerceAtLeast(1)
        return hasSoftDocumentEdges(sampleLight(bitmap, width, height), width, height)
    }

    private fun neededEdge(width: Int, height: Int, edge: Int, page: Page, frame: Crop, laterTurns: Int): Int {
        val turnedWidth = if (laterTurns % 2 == 0) width else height
        val turnedHeight = if (laterTurns % 2 == 0) height else width
        val (w, h) = page.perspective?.pointsIn(frame, turnedWidth, turnedHeight)?.documentSize()
            ?: (turnedWidth.toFloat() to turnedHeight.toFloat())
        val visible = maxOf(w * (page.crop.right - page.crop.left), h * (page.crop.bottom - page.crop.top)).coerceAtLeast(1f)
        // The contour and book mesh need the source outside the final crop during correction.
        val longest = maxOf(width, height)
        val needed = ceil(longest * edge.toDouble() / visible).toInt()
        val limit = floor(longest * sqrt(MAX_RASTER_PIXELS.toDouble() / width / height)).toInt() - 1
        return minOf(needed, limit).coerceAtLeast(1)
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

    private fun Bitmap.warp(shape: PageQuad, frame: Crop, crop: Crop, spots: List<PageSpot>): Bitmap {
        val from = shape.pointsIn(frame, width, height)
        val edge = maxOf(width, height)
        val (documentWidth, documentHeight) = from.documentSize()
        val w = documentWidth.roundToInt().coerceIn(1, edge)
        val h = documentHeight.roundToInt().coerceIn(1, edge)
        val to = floatArrayOf(0f, 0f, w.toFloat(), 0f, w.toFloat(), h.toFloat(), 0f, h.toFloat())
        val transform = Matrix()
        if (!transform.setPolyToPoly(from, 0, to, 0, 4)) {
            return (if (spots.isEmpty()) this else clean(spots, Crop.Full)).cropTo(crop)
        }

        // A narrow source can produce a much larger rectangle after correction.
        // Project only the visible area and bound its allocation before creating the bitmap.
        val area = crop.pixelBounds(w, h)
        val size = rasterSize(
            area.width().toDouble(), area.height().toDouble(),
            maxOf(area.width(), area.height()), allowUpscale = false,
        )
        transform.postTranslate(-area.left.toFloat(), -area.top.toFloat())
        transform.postScale(size.width.toFloat() / area.width(), size.height.toFloat() / area.height())
        val result = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(result)
            canvas.drawBitmap(this, transform, Paint(Paint.FILTER_BITMAP_FLAG))
            if (spots.isNotEmpty()) {
                val visible = Crop(
                    area.left.toFloat() / w, area.top.toFloat() / h,
                    area.right.toFloat() / w, area.bottom.toFloat() / h,
                )
                canvas.drawCleanupSpots(spots, visible)
            }
        } catch (error: Exception) {
            result.recycle()
            throw error
        }
        return replaceWith(result)
    }

    private fun PageQuad.pointsIn(frame: Crop, width: Int, height: Int): FloatArray {
        val points = corners
        val widthScale = (width - 1) / (frame.right - frame.left)
        val heightScale = (height - 1) / (frame.bottom - frame.top)
        return FloatArray(8) { index ->
            val corner = points[index / 2]
            if (index % 2 == 0) (corner.x - frame.left) * widthScale else (corner.y - frame.top) * heightScale
        }
    }

    private fun FloatArray.documentSize(): Pair<Float, Float> {
        fun distance(a: Int, b: Int) = hypot(this[a * 2] - this[b * 2], this[a * 2 + 1] - this[b * 2 + 1])
        return (distance(0, 1) + distance(3, 2)) / 2f to (distance(0, 3) + distance(1, 2)) / 2f
    }

    fun filterBaseMatrix(bitmap: Bitmap, filter: PageFilter): FloatArray? {
        if (filter != PageFilter.AUTO) return filter.colorMatrix()
        val width = minOf(bitmap.width, 24)
        val height = minOf(bitmap.height, 24)
        return filter.colorMatrix(automaticColorGain(sampleLight(bitmap, width, height)))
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

    private fun sampleLight(bitmap: Bitmap, width: Int, height: Int, pixels: IntArray = IntArray(width * height)): IntArray {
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
