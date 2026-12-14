package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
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

internal object PageRasterSource {
    private const val MAX_DECODE_PIXELS = 8_000_000L

    fun bounds(file: File) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
    }

    fun readPhoto(file: File, edge: Int, turns: Int): Bitmap {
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
    fun readJpegRegion(file: File, crop: Crop, edge: Int, turns: Int): Bitmap? {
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

    fun renderPdf(descriptor: ParcelFileDescriptor, index: Int, edge: Int): Bitmap {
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
