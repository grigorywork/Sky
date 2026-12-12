package com.mss9ln.sky

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.PushbackInputStream
import java.util.zip.CRC32

/** Rejects incomplete raster containers without decoding full-resolution pixels. */
internal object ImageContainer {
    fun complete(file: File, mime: String?): Boolean = try {
        when (mime) {
            "image/jpeg" -> PushbackInputStream(file.inputStream().buffered(), BUFFER_SIZE).use { bytes ->
                jpeg(DataInputStream(bytes), bytes)
            }
            "image/png" -> input(file).use(::png)
            "image/webp" -> input(file).use { webp(it, file.length()) }
            "image/heif", "image/heic", "image/avif",
            "image/heif-sequence", "image/heic-sequence", "image/avif-sequence" -> input(file).use { bytes ->
                IsoImageBoxes().apply { read(bytes, file.length()) }.complete
            }
            else -> true
        }
    } catch (_: EOFException) {
        false
    }

    private fun input(file: File) = DataInputStream(file.inputStream().buffered(BUFFER_SIZE))

    private fun jpeg(input: DataInputStream, stream: PushbackInputStream): Boolean {
        if (input.readUnsignedShort() != 0xffd8) return false
        val frame = BaselineFrame()
        val buffer = ByteArray(BUFFER_SIZE)
        var scanned = false
        var marker = input.jpegMarker()
        while (marker != 0xd9) {
            if (marker == 0x01) {
                marker = input.jpegMarker()
                continue
            }
            if (marker == 0xd8 || marker in 0xd0..0xd7) return false
            val length = input.readUnsignedShort() - 2
            if (length < 0) return false
            when (marker) {
                0xc0 -> frame.read(input, length)
                0xda -> {
                    val expected = maxOf(1L, frame.minimumScanBytes(input, length))
                    val entropy = stream.readEntropy(buffer)
                    if (entropy.bytes < expected) return false
                    scanned = true
                    marker = entropy.marker
                    continue
                }
                else -> input.skipFully(length.toLong())
            }
            marker = input.jpegMarker()
        }
        return scanned && frame.complete()
    }

    private fun DataInputStream.jpegMarker(): Int {
        if (readUnsignedByte() != 0xff) throw EOFException()
        return afterJpegPrefix()
    }

    private fun DataInputStream.afterJpegPrefix(): Int {
        var marker = readUnsignedByte()
        while (marker == 0xff) marker = readUnsignedByte()
        return marker
    }

    private fun PushbackInputStream.readEntropy(buffer: ByteArray): JpegEntropy {
        var bytes = 0L
        var prefix = false
        while (true) {
            val count = read(buffer)
            if (count < 0) throw EOFException()
            for (i in 0 until count) {
                val value = buffer[i].toInt() and 255
                if (!prefix) {
                    if (value == 0xff) prefix = true else bytes++
                    continue
                }
                when (value) {
                    0xff -> continue
                    0 -> bytes++
                    1, in 0xd0..0xd7 -> Unit
                    else -> {
                        unread(buffer, i + 1, count - i - 1)
                        return JpegEntropy(value, bytes)
                    }
                }
                prefix = false
            }
        }
    }

    private data class JpegEntropy(val marker: Int, val bytes: Long)

    private class BaselineFrame {
        private val sampling = IntArray(256)
        private val scanned = BooleanArray(256)
        private var width = 0
        private var height = 0
        private var horizontal = 0
        private var vertical = 0

        fun read(input: DataInputStream, length: Int) {
            if (length < 6 || input.readUnsignedByte() != 8) throw EOFException()
            height = input.readUnsignedShort()
            width = input.readUnsignedShort()
            val components = input.readUnsignedByte()
            if (width == 0 || components == 0 || length != 6 + 3 * components) throw EOFException()
            sampling.fill(0)
            scanned.fill(false)
            horizontal = 0
            vertical = 0
            repeat(components) {
                val id = input.readUnsignedByte()
                val sample = input.readUnsignedByte()
                input.readUnsignedByte()
                val x = sample shr 4
                val y = sample and 15
                if (x !in 1..4 || y !in 1..4 || sampling[id] != 0) throw EOFException()
                sampling[id] = sample
                horizontal = maxOf(horizontal, x)
                vertical = maxOf(vertical, y)
            }
        }

        fun minimumScanBytes(input: DataInputStream, length: Int): Long {
            if (length < 4) throw EOFException()
            val components = input.readUnsignedByte()
            if (components == 0 || length != 4 + 2 * components) throw EOFException()
            var blocks = 0L
            repeat(components) {
                val id = input.readUnsignedByte()
                input.readUnsignedByte()
                if (width == 0 || height == 0) return@repeat
                val x = sampling[id] shr 4
                val y = sampling[id] and 15
                if (x == 0 || scanned[id]) throw EOFException()
                scanned[id] = true
                blocks += if (components == 1) {
                    ceiling(width * x, 8 * horizontal) * ceiling(height * y, 8 * vertical)
                } else {
                    ceiling(width, 8 * horizontal) * ceiling(height, 8 * vertical) * x * y
                }
            }
            input.skipFully(3)
            // Baseline JPEG needs at least one Huffman bit for DC and one for AC per block.
            return (blocks + 3) / 4
        }

        fun complete(): Boolean =
            height == 0 || sampling.indices.all { sampling[it] == 0 || scanned[it] }

        private fun ceiling(value: Int, divisor: Int): Long = (value.toLong() + divisor - 1) / divisor
    }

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

    private fun DataInputStream.skipFully(count: Long) {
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

    private const val BUFFER_SIZE = 64 * 1024
    private const val UINT_MASK = 0xffffffffL
    private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
}
