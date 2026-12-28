package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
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
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal object PageRasterSource {
    private const val MAX_FULL_JPEG_PIXELS = 13_000_000L

    fun bounds(file: File) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
    }

    fun readPhoto(file: File, edge: Int, turns: Int): Bitmap =
        decodePhoto(file, bounds(file), edge).transformRaster(photoTransform(file, turns))

    fun readCapturePreview(file: File, edge: Int): Bitmap =
        decodePhoto(file, bounds(file), edge, sampleEdge = edge * 5 / 6).transformRaster(photoTransform(file, 0))

    fun canReadPreview(file: File, options: BitmapFactory.Options): Boolean = try {
        decodePhoto(file, options, 480).recycle()
        true
    } catch (_: IOException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

    fun readDetailedPhoto(
        file: File,
        edge: Int,
        crop: Crop,
        turns: Int,
        workingEdge: ((Int, Int) -> Int)?,
        checkpoint: () -> Unit,
    ): Bitmap {
        val options = bounds(file)
        val width = options.outWidth
        val height = options.outHeight
        if (width <= 0 || height <= 0) throw IOException("Фото не открывается")
        val transform = photoTransform(file, turns)
        val raw = Rect(0, 0, width, height)
        val frame = RectF(raw).apply { transform.mapRect(this) }
        val upright = crop.pixelBounds(frame.width().roundToInt(), frame.height().roundToInt())
        val plannedEdge = workingEdge?.invoke(upright.width(), upright.height()) ?: edge
        val targetEdge = boundedRasterEdge(upright.width().toDouble(), upright.height().toDouble(), plannedEdge)
        val pixels = width.toLong() * height
        val jpeg = options.outMimeType == "image/jpeg"
        if (crop == Crop.Full && jpeg && pixels <= MAX_FULL_JPEG_PIXELS) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && pixels > MAX_RASTER_PIXELS && max(width, height) > targetEdge) {
                decodeLargeJpeg(file, turns, targetEdge)?.let { return it }
            }
            return decodePhoto(file, options, targetEdge, MAX_FULL_JPEG_PIXELS).transformRaster(transform)
        }

        // The editor stores the crop after EXIF and manual rotation. Decode it in source coordinates.
        val reverse = Matrix()
        val source = RectF(upright).apply {
            offset(frame.left, frame.top)
            if (!transform.invert(reverse)) throw IOException("Фото не открывается")
            reverse.mapRect(this)
        }
        val area = Rect().apply { source.round(this) }
        if (!area.intersect(raw)) throw IOException("Фото не открывается")
        val size = rasterSize(area.width().toDouble(), area.height().toDouble(), targetEdge, allowUpscale = false)
        if (jpeg || options.outMimeType == "image/png" || options.outMimeType == "image/webp") {
            RegionRaster.decode(file, area, size, transform, jpeg, checkpoint)?.let { return it }
        }

        val scale = max(size.width, size.height).toDouble() / max(area.width(), area.height())
        val fullEdge = (max(width, height) * scale).roundToInt().coerceAtLeast(1)
        return decodePhoto(file, options, fullEdge).transformRaster(transform).cropTo(crop)
    }

    private fun decodePhoto(
        file: File,
        options: BitmapFactory.Options,
        edge: Int,
        pixelLimit: Long = MAX_RASTER_PIXELS,
        sampleEdge: Int = edge,
    ): Bitmap {
        options.inJustDecodeBounds = false
        val longest = max(options.outWidth, options.outHeight)
        val pixels = options.outWidth.toLong() * options.outHeight
        var sample = 1
        while (longest / sample >= 2L * sampleEdge || pixels / sample / sample > pixelLimit) sample *= 2
        options.inSampleSize = sample
        val sampledLongest = ((longest.toLong() + options.inSampleSize - 1) / options.inSampleSize).toInt()
        if (sampledLongest > edge) {
            // Request the final raster size in the decoder instead of decoding an oversized bitmap first.
            options.inDensity = sampledLongest
            options.inTargetDensity = edge
            options.inScaled = true
        }
        val bitmap = BitmapFactory.decodeFile(file.path, options) ?: throw IOException("Фото не открывается")
        return bitmap.fitRaster(edge)
    }

    fun photoTransform(file: File, turns: Int): Matrix {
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
    private fun decodeLargeJpeg(file: File, turns: Int, edge: Int): Bitmap? {
        val bitmap = try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                val (width, height) = info.size.let { it.width to it.height }
                val size = rasterSize(width.toDouble(), height.toDouble(), edge, allowUpscale = false)
                // JPEGs can decode directly to the export dimensions without a full-resolution bitmap.
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetSize(size.width, size.height)
            }
        } catch (_: IOException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        bitmap.density = Bitmap.DENSITY_NONE
        if (turns == 0) return bitmap
        val rotation = Matrix().apply { setRotate(turns * 90f) }
        return bitmap.transformRaster(rotation)
    }

    fun renderPdf(
        descriptor: ParcelFileDescriptor,
        index: Int,
        edge: Int,
        crop: Crop,
        turns: Int,
        workingEdge: ((Int, Int) -> Int)?,
    ): Bitmap {
        val renderer = try {
            PdfRenderer(descriptor)
        } catch (error: Exception) {
            descriptor.close()
            throw error
        }
        return renderer.use {
            renderer.openPage(index).use { page ->
                val frame = crop.turned(-turns)
                val source = RectF(
                    frame.left * page.width, frame.top * page.height,
                    frame.right * page.width, frame.bottom * page.height,
                )
                val width = source.width().coerceAtLeast(.001f)
                val height = source.height().coerceAtLeast(.001f)
                val target = workingEdge?.let { plan ->
                    val w = width.roundToInt().coerceAtLeast(1)
                    val h = height.roundToInt().coerceAtLeast(1)
                    if (turns % 2 == 0) plan(w, h) else plan(h, w)
                } ?: edge
                val size = rasterSize(width.toDouble(), height.toDouble(), target, allowUpscale = true)
                val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
                try {
                    bitmap.eraseColor(Color.WHITE)
                    val matrix = if (crop == Crop.Full) null else Matrix().apply {
                        val scaleX = size.width / width
                        val scaleY = size.height / height
                        setScale(scaleX, scaleY)
                        postTranslate(-source.left * scaleX, -source.top * scaleY)
                    }
                    page.render(bitmap, null, matrix, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap.transformRaster(Matrix().apply { setRotate(turns * 90f) })
                } catch (error: Exception) {
                    bitmap.recycle()
                    throw error
                }
            }
        }
    }
}

internal data class RasterSize(val width: Int, val height: Int)

internal fun rasterSize(width: Double, height: Double, edge: Int, allowUpscale: Boolean): RasterSize {
    val scale = boundedRasterEdge(width, height, edge) / max(width, height)
    val ratio = if (allowUpscale) scale else minOf(1.0, scale)
    val w = (width * ratio).roundToInt().coerceAtLeast(1)
    val h = (height * ratio).roundToInt().coerceAtLeast(1)
    // Multiplying by the scale can round a half-pixel differently from the aspect ratio calculation.
    return if (w >= h) RasterSize(w, minOf(h, (MAX_RASTER_PIXELS / w).toInt()))
    else RasterSize(minOf(w, (MAX_RASTER_PIXELS / h).toInt()), h)
}

private fun boundedRasterEdge(width: Double, height: Double, edge: Int): Int {
    val aspect = minOf(width, height) / max(width, height)
    val limit = sqrt(MAX_RASTER_PIXELS / aspect).toInt()
    val bounded = edge.coerceIn(1, limit.coerceAtLeast(1))
    val other = (bounded * aspect).roundToInt().coerceAtLeast(1)
    return minOf(bounded, (MAX_RASTER_PIXELS / other).toInt())
}

internal fun Bitmap.transformRaster(transform: Matrix): Bitmap =
    if (transform.isIdentity) this else replaceWith(Bitmap.createBitmap(this, 0, 0, width, height, transform, true))

internal fun Bitmap.fitRaster(edge: Int): Bitmap {
    density = Bitmap.DENSITY_NONE
    val scale = edge.toFloat() / max(width, height)
    if (scale >= 1f) return this
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    return replaceWith(Bitmap.createScaledBitmap(this, w, h, true))
}

internal fun Bitmap.cropTo(region: Crop): Bitmap {
    if (region == Crop.Full) return this
    val area = region.pixelBounds(width, height)
    return replaceWith(Bitmap.createBitmap(this, area.left, area.top, area.width(), area.height()))
}

internal fun Crop.turned(turns: Int): Crop {
    var result = this
    repeat(Math.floorMod(turns, 4)) { result = result.rotateClockwise() }
    return result
}

internal fun Page.rasterCropAtSource(): Crop = region.turned(turns).part(crop)

private fun Crop.part(crop: Crop): Crop {
    if (crop == Crop.Full) return this
    val width = right - left
    val height = bottom - top
    val x = (left + crop.left * width).coerceIn(left, Math.nextDown(right))
    val y = (top + crop.top * height).coerceIn(top, Math.nextDown(bottom))
    val endX = (left + crop.right * width).coerceIn(Math.nextUp(x), right)
    val endY = (top + crop.bottom * height).coerceIn(Math.nextUp(y), bottom)
    return Crop(x, y, endX, endY)
}

internal fun Crop.pixelBounds(width: Int, height: Int): Rect {
    val x = (left * width).roundToInt().coerceIn(0, width - 1)
    val y = (top * height).roundToInt().coerceIn(0, height - 1)
    return Rect(x, y, (right * width).roundToInt().coerceIn(x + 1, width), (bottom * height).roundToInt().coerceIn(y + 1, height))
}

internal fun Bitmap.replaceWith(replacement: Bitmap): Bitmap {
    if (this !== replacement) recycle()
    return replacement
}
