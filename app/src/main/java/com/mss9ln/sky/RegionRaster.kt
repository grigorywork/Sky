package com.mss9ln.sky

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Size
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

internal const val MAX_RASTER_PIXELS = 8_000_000L

internal object RegionRaster {
    private const val FILTER_ROWS = 2
    private const val MAX_NON_JPEG_SOURCE_PIXELS = 12_500_000L
    private const val MAX_NON_JPEG_STRIP_PIXELS = 2_000_000L

    @Suppress("DEPRECATION")
    fun decode(
        file: File,
        area: Rect,
        size: Size,
        transform: Matrix,
        jpeg: Boolean,
        checkpoint: () -> Unit,
    ): Bitmap? {
        val edge = maxOf(size.width, size.height)
        val longest = maxOf(area.width(), area.height())
        val shortest = minOf(area.width(), area.height())
        var sample = 1
        while (longest / sample >= 2L * edge && shortest / sample >= 2) sample *= 2
        val sampledWidth = (area.width() + sample - 1) / sample
        val sampledHeight = (area.height() + sample - 1) / sample
        val needsStrips = sampledWidth.toLong() * sampledHeight > MAX_RASTER_PIXELS
        if (needsStrips && !jpeg && area.width().toLong() * area.height() > MAX_NON_JPEG_SOURCE_PIXELS) return null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return try {
            val decoder = BitmapRegionDecoder.newInstance(file.path, false) ?: return null
            try {
                if (needsStrips) decoder.decodeStrips(
                    area, size, transform, sampledWidth, options, preserveAlpha = !jpeg, checkpoint = checkpoint,
                )
                else decoder.decodeRegion(area, options)?.let { bitmap ->
                    bitmap.replaceWith(Bitmap.createScaledBitmap(bitmap, size.width, size.height, true))
                        .apply { density = Bitmap.DENSITY_NONE }
                        .transformRaster(transform)
                }
            } finally {
                decoder.recycle()
            }
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun BitmapRegionDecoder.decodeStrips(
        area: Rect,
        size: Size,
        transform: Matrix,
        sampledWidth: Int,
        options: BitmapFactory.Options,
        preserveAlpha: Boolean,
        checkpoint: () -> Unit,
    ): Bitmap {
        val sample = options.inSampleSize
        val rows = area.height() / sample
        // The extra row leaves room for an uneven last sample at the bottom of the source.
        val stripBudget = if (preserveAlpha) MAX_NON_JPEG_STRIP_PIXELS else MAX_RASTER_PIXELS
        val stripRows = (stripBudget / sampledWidth).toInt() - 2 * FILTER_ROWS - 1
        if (stripRows <= 0) throw IOException("Фото не открывается")
        val upright = RectF(0f, 0f, size.width.toFloat(), size.height.toFloat()).apply { transform.mapRect(this) }
        val result = Bitmap.createBitmap(upright.width().roundToInt(), upright.height().roundToInt(), Bitmap.Config.ARGB_8888)
        result.density = Bitmap.DENSITY_NONE
        result.setHasAlpha(preserveAlpha)
        // Draw the strips directly into the export orientation.
        val placement = Matrix(transform).apply { postTranslate(-upright.left, -upright.top) }
        val canvas = Canvas(result).apply { concat(placement) }
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val scale = size.height.toFloat() / rows
        try {
            for (start in 0 until rows step stripRows) {
                checkpoint()
                val end = minOf(rows, start + stripRows)
                val top = maxOf(0, start - FILTER_ROWS)
                val bottom = minOf(rows, end + FILTER_ROWS)
                val source = Rect(
                    area.left, area.top + top * sample, area.right,
                    if (bottom == rows) area.bottom else area.top + bottom * sample,
                )
                val strip = decodeRegion(source, options) ?: throw IOException("Фото не открывается")
                try {
                    val saved = canvas.save()
                    canvas.clipRect(0f, start * scale, size.width.toFloat(), end * scale)
                    canvas.drawBitmap(strip, null, RectF(0f, top * scale, size.width.toFloat(), (top + strip.height) * scale), paint)
                    canvas.restoreToCount(saved)
                } finally {
                    strip.recycle()
                }
            }
            return result
        } catch (error: Exception) {
            result.recycle()
            throw error
        }
    }
}
