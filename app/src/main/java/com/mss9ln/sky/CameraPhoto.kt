package com.mss9ln.sky

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

internal const val CAMERA_JPEG_QUALITY = 96
// Include regular 4096 × 3072 and 4160 × 3120 still outputs from rear cameras.
internal const val MAX_CAPTURE_JPEG_PIXELS = 13_000_000L

internal fun Image.writeCameraJpeg(photo: File, orientation: Int) {
    when (format) {
        ImageFormat.JPEG -> {
            val bytes = planes[0].buffer
            photo.outputStream().channel.use { channel ->
                while (bytes.hasRemaining()) channel.write(bytes)
            }
        }
        ImageFormat.YUV_420_888 -> {
            val crop = cropRect
            val left = (crop.left + 1) and -2
            val top = (crop.top + 1) and -2
            val area = YuvArea(left, top, (crop.right and -2) - left, (crop.bottom and -2) - top)
            val bytes = toNv21(planes.map { YuvPlane(it.buffer, it.rowStride, it.pixelStride) }, area)
            val yuv = YuvImage(bytes, ImageFormat.NV21, area.width, area.height, null)
            photo.outputStream().use { output ->
                if (!yuv.compressToJpeg(Rect(0, 0, area.width, area.height), CAMERA_JPEG_QUALITY, output)) {
                    throw IOException("JPEG не записан")
                }
            }
            val exifOrientation = when (orientation) {
                90 -> ExifInterface.ORIENTATION_ROTATE_90
                180 -> ExifInterface.ORIENTATION_ROTATE_180
                270 -> ExifInterface.ORIENTATION_ROTATE_270
                else -> ExifInterface.ORIENTATION_NORMAL
            }
            if (exifOrientation != ExifInterface.ORIENTATION_NORMAL) {
                ExifInterface(photo).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, exifOrientation.toString())
                    saveAttributes()
                }
            }
        }
        else -> throw IOException("Формат камеры недоступен")
    }
}

internal data class YuvArea(val left: Int, val top: Int, val width: Int, val height: Int)

internal data class YuvPlane(val buffer: ByteBuffer, val rowStride: Int, val pixelStride: Int)

internal fun toNv21(planes: List<YuvPlane>, area: YuvArea): ByteArray {
    val (left, top, width, height) = area
    require(planes.size == 3 && left >= 0 && top >= 0 && width > 0 && height > 0)
    require((left or top or width or height) % 2 == 0)
    val lumaBytes = width * height
    val chroma = YuvArea(left / 2, top / 2, width / 2, height / 2)
    return ByteArray(lumaBytes + lumaBytes / 2).also { pixels ->
        planes[0].copy(area, pixels, start = 0, step = 1)
        planes[2].copy(chroma, pixels, start = lumaBytes, step = 2)
        planes[1].copy(chroma, pixels, start = lumaBytes + 1, step = 2)
    }
}

private fun YuvPlane.copy(area: YuvArea, target: ByteArray, start: Int, step: Int) {
    val (left, top, width, height) = area
    val input = buffer.duplicate()
    val base = input.position() + top * rowStride + left * pixelStride
    val row = if (pixelStride == 1 && step == 1) null else ByteArray((width - 1) * pixelStride + 1)
    repeat(height) { y ->
        input.position(base + y * rowStride)
        val offset = start + y * width * step
        if (row == null) {
            input.get(target, offset, width)
        } else {
            input.get(row)
            repeat(width) { x -> target[offset + x * step] = row[x * pixelStride] }
        }
    }
}
