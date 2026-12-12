package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.roundToInt

internal object PageImages {
    fun isImage(file: File): Boolean {
        val bounds = bounds(file)
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    fun render(
        file: File,
        page: Page,
        edge: Int,
        applyFilter: Boolean = false,
        whiteBackground: Boolean = applyFilter,
    ): Bitmap {
        var bitmap = page.pdfIndex?.let { renderPdf(file, it, edge) } ?: readPhoto(file, edge)
        try {
            bitmap = bitmap.cropTo(page.region)
            if (page.turns != 0) {
                val rotation = Matrix().apply { setRotate(page.turns * 90f) }
                bitmap = bitmap.replaceWith(Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, rotation, true))
            }
            bitmap = bitmap.cropTo(page.crop)
            if (applyFilter) {
                val matrix = filterMatrix(bitmap, page.filter)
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
            return bitmap
        } catch (error: Exception) {
            bitmap.recycle()
            throw error
        }
    }

    private fun Bitmap.cropTo(region: Crop): Bitmap {
        if (region == Crop.Full) return this
        val x = (region.left * width).roundToInt().coerceIn(0, width - 1)
        val y = (region.top * height).roundToInt().coerceIn(0, height - 1)
        val right = (region.right * width).roundToInt().coerceIn(x + 1, width)
        val bottom = (region.bottom * height).roundToInt().coerceIn(y + 1, height)
        return replaceWith(Bitmap.createBitmap(this, x, y, right - x, bottom - y))
    }

    fun filterMatrix(bitmap: Bitmap, filter: PageFilter): FloatArray? {
        if (filter != PageFilter.AUTO) return filter.colorMatrix()
        val bins = IntArray(256)
        val columns = minOf(bitmap.width, 24)
        val rows = minOf(bitmap.height, 24)
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                val pixel = bitmap.getPixel(column * bitmap.width / columns, row * bitmap.height / rows)
                val intensity = (77 * Color.red(pixel) + 150 * Color.green(pixel) + 29 * Color.blue(pixel)) / 256
                val alpha = Color.alpha(pixel)
                val onWhite = (intensity * alpha + 255 * (255 - alpha)) / 255
                bins[onWhite]++
            }
        }
        val tail = (columns * rows * 0.02f).roundToInt()
        fun percentile(count: Int): Int {
            var seen = 0
            return bins.indexOfFirst {
                seen += it
                seen > count
            }.coerceAtLeast(0)
        }
        val dark = percentile(tail)
        val light = percentile(columns * rows - 1 - tail)
        if (light - dark < 12) return null
        val gain = (255f / (light - dark)).coerceAtMost(2f)
        return filter.colorMatrix(Contrast(gain, -dark * gain))
    }

    private fun bounds(file: File) = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.path, this)
    }

    private fun readPhoto(file: File, edge: Int): Bitmap {
        val options = bounds(file)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        val longest = max(options.outWidth, options.outHeight)
        while (longest / options.inSampleSize > edge * 1.35f) options.inSampleSize *= 2
        var bitmap = BitmapFactory.decodeFile(file.path, options) ?: throw IOException("Фото не открывается")
        val scale = edge.toFloat() / max(bitmap.width, bitmap.height)
        if (scale < 1f) {
            bitmap = bitmap.replaceWith(Bitmap.createScaledBitmap(
                bitmap, max(1, (bitmap.width * scale).roundToInt()), max(1, (bitmap.height * scale).roundToInt()), true,
            ))
        }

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
        if (!transform.isIdentity) {
            bitmap = bitmap.replaceWith(Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, transform, true))
        }
        return bitmap
    }

    private fun renderPdf(file: File, index: Int, edge: Int): Bitmap {
        val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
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
