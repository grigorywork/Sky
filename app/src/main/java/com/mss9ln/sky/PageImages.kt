package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.hypot
import kotlin.math.roundToInt

internal object PageImages {
    private const val MAX_DECODE_PIXELS = 8_000_000L

    fun isImage(file: File): Boolean {
        val bounds = bounds(file)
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
            readJpegRegion(file, sourceCrop, edge, if (rotateWithExif) page.turns else 0)
        }
        var bitmap = croppedPhoto ?: page.pdfIndex?.let { index ->
            val descriptor = if (pdfCache == null) ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            else PdfPreviews.open(file, pdfCache, checkpoint)
            renderPdf(descriptor, index, edge)
        } ?: readPhoto(file, edge, if (rotateWithExif) page.turns else 0)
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

    private fun Crop.pixelBounds(width: Int, height: Int): Rect {
        val x = (left * width).roundToInt().coerceIn(0, width - 1)
        val y = (top * height).roundToInt().coerceIn(0, height - 1)
        return Rect(x, y, (right * width).roundToInt().coerceIn(x + 1, width), (bottom * height).roundToInt().coerceIn(y + 1, height))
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

    private fun bounds(file: File) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
    }

    private fun readPhoto(file: File, edge: Int, turns: Int): Bitmap {
        val options = bounds(file)
        options.inJustDecodeBounds = false
        val longest = max(options.outWidth, options.outHeight)
        val pixels = options.outWidth.toLong() * options.outHeight
        val detailedJpeg = edge >= HIGH_EXPORT_EDGE && longest > edge &&
            pixels > MAX_DECODE_PIXELS && options.outMimeType == "image/jpeg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && detailedJpeg) {
            decodeLargeJpeg(file, turns)?.let { return it }
        }
        // Android 8 can use decoder density scaling for the bounded camera resolution.
        val cameraSizedDecode = Build.VERSION.SDK_INT < Build.VERSION_CODES.P &&
            detailedJpeg && pixels <= MAX_CAPTURE_JPEG_PIXELS
        val pixelLimit = if (cameraSizedDecode) MAX_CAPTURE_JPEG_PIXELS else MAX_DECODE_PIXELS
        options.inSampleSize = photoSample(longest, pixels, edge, pixelLimit)
        val sampledLongest = ((longest.toLong() + options.inSampleSize - 1) / options.inSampleSize).toInt()
        if (sampledLongest > edge) {
            // Request the final raster size in the decoder instead of decoding an oversized bitmap first.
            options.inDensity = sampledLongest
            options.inTargetDensity = edge
            options.inScaled = true
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: throw IOException("Фото не открывается")
        return bitmap.fitPhoto(edge).transformPhoto(photoTransform(file, turns))
    }

    @Suppress("DEPRECATION")
    private fun readJpegRegion(file: File, crop: Crop, edge: Int, turns: Int): Bitmap? {
        val original = bounds(file)
        val (width, height) = original.outWidth to original.outHeight
        if (minOf(width, height) <= 0 || max(width, height) <= edge || original.outMimeType != "image/jpeg") return null
        val transform = photoTransform(file, turns)
        val frame = RectF(0f, 0f, width.toFloat(), height.toFloat()).apply { transform.mapRect(this) }
        // The editor stores the crop in upright coordinates. Decode that area in the JPEG's coordinates.
        val upright = RectF(crop.pixelBounds(frame.width().roundToInt(), frame.height().roundToInt()))
        upright.offset(frame.left, frame.top)
        val reverse = Matrix()
        if (!transform.invert(reverse)) return null
        reverse.mapRect(upright)
        val area = Rect().apply { upright.round(this) }
        if (!area.intersect(0, 0, width, height)) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = photoSample(max(area.width(), area.height()), area.width().toLong() * area.height(), edge)
        }
        val bitmap = try {
            val decoder = BitmapRegionDecoder.newInstance(file.path, false) ?: return null
            try {
                decoder.decodeRegion(area, options)
            } finally {
                decoder.recycle()
            }
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        } ?: return null
        return bitmap.fitPhoto(edge).transformPhoto(transform)
    }

    private fun photoSample(longest: Int, pixels: Long, edge: Int, pixelLimit: Long = MAX_DECODE_PIXELS): Int {
        var sample = 1
        while (longest / sample >= 2L * edge || pixels / sample / sample > pixelLimit) sample *= 2
        return sample
    }

    private fun Bitmap.fitPhoto(edge: Int): Bitmap {
        density = Bitmap.DENSITY_NONE
        val scale = edge.toFloat() / max(width, height)
        if (scale >= 1f) return this
        return replaceWith(Bitmap.createScaledBitmap(
            this, max(1, (width * scale).roundToInt()), max(1, (height * scale).roundToInt()), true,
        ))
    }

    private fun Bitmap.transformPhoto(transform: Matrix): Bitmap =
        if (transform.isIdentity) this else replaceWith(Bitmap.createBitmap(this, 0, 0, width, height, transform, true))

    private fun photoTransform(file: File, turns: Int): Matrix {
        val orientation = try {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val transform = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> transform.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> transform.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> transform.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                transform.setRotate(90f)
                transform.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> transform.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                transform.setRotate(-90f)
                transform.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> transform.setRotate(-90f)
        }
        if (turns != 0) transform.postRotate(turns * 90f)
        return transform
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private fun decodeLargeJpeg(file: File, turns: Int): Bitmap? {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val (width, height) = info.size.let { it.width to it.height }
                val scale = HIGH_EXPORT_EDGE.toFloat() / max(width, height)
                // JPEGs can decode directly to the export dimensions without a full-resolution bitmap.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize((width * scale).roundToInt().coerceAtLeast(1), (height * scale).roundToInt().coerceAtLeast(1))
            }
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        bitmap.density = Bitmap.DENSITY_NONE
        if (turns == 0) return bitmap
        val rotation = Matrix().apply { setRotate(turns * 90f) }
        return bitmap.transformPhoto(rotation)
    }

    private fun renderPdf(descriptor: ParcelFileDescriptor, index: Int, edge: Int): Bitmap {
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
        return renderer.use {
            renderer.openPage(index).use { page ->
                val scale = edge.toFloat() / max(page.width, page.height)
                val bitmap = Bitmap.createBitmap(
                    max(1, (page.width * scale).roundToInt()),
                    max(1, (page.height * scale).roundToInt()),
                    Bitmap.Config.ARGB_8888,
                )
                try {
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                } catch (error: Exception) {
                    bitmap.recycle()
                    throw error
                }
            }
        }
    }

    private fun Bitmap.replaceWith(replacement: Bitmap): Bitmap {
        if (this !== replacement) recycle()
        return replacement
    }
}
