package com.mss9ln.sky

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.util.zip.CRC32

/** Rejects incomplete raster containers without decoding full-resolution pixels. */
internal object ImageContainer {
    fun complete(file: File, mime: String?): Boolean = try {
        when (mime) {
            "image/jpeg" -> JpegContainer.complete(file)
            "image/png" -> input(file).use(::png)
            "image/webp" -> input(file).use { webp(it, file.length()) }
            in ISO_IMAGES -> input(file).use { bytes ->
                IsoImageBoxes().apply { read(bytes, file.length()) }.complete
            }
            else -> true
        }
    } catch (_: EOFException) {
        false
    }

    fun isIsoImage(mime: String?): Boolean = mime in ISO_IMAGES

    private fun input(file: File) = DataInputStream(file.inputStream().buffered(BUFFER_SIZE))

    private fun png(input: DataInputStream): Boolean {
        val signature = ByteArray(8).also(input::readFully)
        if (!signature.contentEquals(PNG_SIGNATURE)) return false
        val buffer = ByteArray(BUFFER_SIZE)
        val tag = ByteArray(4)
        val crc = CRC32()
        var header = false
        var pixels = false
        while (true) {
            val length = input.readInt()
            if (length < 0) return false
            input.readFully(tag)
            val name = tag.toString(Charsets.US_ASCII)
            if (!header && name != "IHDR") return false
            if (name == "IHDR" && (header || length != 13)) return false
            if ((tag[0].toInt() and 32) == 0) {
                crc.reset()
                crc.update(tag)
                var remaining = length
                while (remaining > 0) {
                    val count = minOf(buffer.size, remaining)
                    input.readFully(buffer, 0, count)
                    crc.update(buffer, 0, count)
                    remaining -= count
                }
                if ((input.readInt().toLong() and UINT_MASK) != crc.value) return false
            } else {
                input.skipFully(length.toLong() + 4)
            }
            if (name == "IEND") return length == 0 && pixels
            header = true
            if (name == "IDAT" && length > 0) pixels = true
        }
    }

    private fun webp(input: DataInputStream, fileLength: Long): Boolean {
        if (input.tag() != "RIFF") return false
        val size = input.riffSize()
        if (size < 12 || size + 8 > fileLength || input.tag() != "WEBP") return false
        var remaining = size - 4
        var pixels = false
        while (remaining >= 8) {
            val tag = input.tag()
            val length = input.riffSize()
            val padded = length + length % 2
            if (padded > remaining - 8) return false
            input.skipFully(padded)
            remaining -= padded + 8
            if (length > 0 && (tag == "VP8 " || tag == "VP8L" || tag == "ANMF")) pixels = true
        }
        return remaining == 0L && pixels
    }

    private class IsoImageBoxes {
        private var fileType = false
        private var imageData = false
        val complete get() = fileType && imageData

        fun read(input: DataInputStream, length: Long, metadata: Boolean = false) {
            var remaining = length
            while (remaining > 0) {
                if (remaining < 8) throw EOFException()
                val size32 = input.readInt().toLong() and UINT_MASK
                val tag = input.tag()
                val header = if (size32 == 1L) 16L else 8L
                if (remaining < header) throw EOFException()
                val size = when (size32) {
                    0L -> remaining
                    1L -> input.readLong()
                    else -> size32
                }
                if (size < header || size > remaining) throw EOFException()
                val content = size - header
                if (tag == "meta" && !metadata) {
                    if (content < 4) throw EOFException()
                    input.skipFully(4)
                    read(input, content - 4, metadata = true)
                } else {
                    if (tag == "ftyp" && !metadata && content >= 8) fileType = true
                    if (tag == (if (metadata) "idat" else "mdat") && content > 0) imageData = true
                    input.skipFully(content)
                }
                remaining -= size
            }
        }
    }

    private fun DataInputStream.tag() = ByteArray(4).also(::readFully).toString(Charsets.US_ASCII)
    private fun DataInputStream.riffSize() = Integer.reverseBytes(readInt()).toLong() and UINT_MASK

    private const val BUFFER_SIZE = 64 * 1024
    private const val UINT_MASK = 0xffffffffL
    private val ISO_IMAGES = setOf(
        "image/heif", "image/heic", "image/avif", "image/heif-sequence", "image/heic-sequence", "image/avif-sequence",
    )
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
}

internal fun DataInputStream.skipFully(count: Long) {
    var remaining = count
    while (remaining > 0) {
        val skipped = skip(remaining)
        if (skipped > 0) {
            remaining -= skipped
        } else {
            readUnsignedByte()
            remaining--
        }
    }
}
