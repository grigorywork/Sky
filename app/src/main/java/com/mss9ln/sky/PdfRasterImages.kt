package com.mss9ln.sky

import android.graphics.Bitmap
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceGray
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream

internal fun losslessPageImage(
    document: PDDocument,
    image: Bitmap,
    grayscale: Boolean,
    checkpoint: () -> Unit,
): PDImageXObject {
    val raster = PDImageXObject(document).apply {
        width = image.width
        height = image.height
        bitsPerComponent = 8
        colorSpace = if (grayscale) PDDeviceGray.INSTANCE else PDDeviceRGB.INSTANCE
    }
    val width = image.width
    val pixels = IntArray(width)
    val row = ByteArray(if (grayscale) width else width * 3)
    val stream = raster.cosObject
    stream.setItem(COSName.FILTER, COSName.FLATE_DECODE)
    // Keep only one decoded row while writing compressed data into the PDF's scratch stream.
    stream.createRawOutputStream().writeDeflated(grayscale) { encoded ->
        for (y in 0 until image.height) {
            checkpoint()
            image.getPixels(pixels, 0, width, 0, y, width, 1)
            if (grayscale) {
                for (x in pixels.indices) row[x] = (pixels[x] ushr 16).toByte()
            } else {
                var index = 0
                for (pixel in pixels) {
                    row[index++] = (pixel ushr 16).toByte()
                    row[index++] = (pixel ushr 8).toByte()
                    row[index++] = pixel.toByte()
                }
            }
            encoded.write(row)
        }
    }
    return raster
}

private inline fun OutputStream.writeDeflated(grayscale: Boolean, block: (OutputStream) -> Unit) {
    if (grayscale) return DeflaterOutputStream(buffered()).use(block)
    // Level 3 reduces CPU time on noisy RGB scans. Neither path quantizes the pixels.
    val compressor = Deflater(3)
    try {
        DeflaterOutputStream(this, compressor, 32 * 1024).use(block)
    } finally {
        compressor.end()
    }
}
