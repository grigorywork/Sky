package com.mss9ln.sky

import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.PushbackInputStream

/** Checks explicit baseline scans without reconstructing the JPEG pixels. */
internal object JpegContainer {
    private const val BUFFER_SIZE = 8 * 1024
    private const val BASELINE = 0xc0
    private const val HUFFMAN = 0xc4
    private const val START_IMAGE = 0xd8
    private const val END_IMAGE = 0xd9
    private const val START_SCAN = 0xda
    private const val RESTART_INTERVAL = 0xdd
    private const val FIRST_RESTART = 0xd0
    private const val LAST_RESTART = 0xd7

    fun complete(file: File): Boolean =
        PushbackInputStream(file.inputStream().buffered(BUFFER_SIZE), BUFFER_SIZE).use { stream ->
            checkImage(DataInputStream(stream), stream)
        }

    fun components(file: File): Int? = try {
        DataInputStream(file.inputStream().buffered(BUFFER_SIZE)).use { it.frameComponents() }
    } catch (_: EOFException) {
        null
    }

    private fun DataInputStream.frameComponents(): Int? {
        if (readUnsignedShort() != 0xffd8) return null
        while (true) {
            val marker = marker()
            if (marker == START_SCAN || marker == END_IMAGE || marker == START_IMAGE ||
                marker in FIRST_RESTART..LAST_RESTART
            ) return null
            if (marker == 0x01) continue
            val length = readUnsignedShort() - 2
            if (length < 0) return null
            if (marker in BASELINE..0xc2) {
                if (length < 6 || readUnsignedByte() != 8) return null
                skipFully(4)
                return readUnsignedByte()
            }
            skipFully(length.toLong())
        }
    }

    private fun checkImage(input: DataInputStream, stream: PushbackInputStream): Boolean {
        if (input.readUnsignedShort() != 0xffd8) return false
        val frame = BaselineFrame()
        val tables = arrayOfNulls<HuffmanTable>(32)
        val buffer = ByteArray(BUFFER_SIZE)
        var scanned = false
        var restart = 0
        var marker = input.marker()
        while (marker != END_IMAGE) {
            if (marker == 0x01) {
                marker = input.marker()
                continue
            }
            if (marker == START_IMAGE || marker in FIRST_RESTART..LAST_RESTART) return false
            val length = input.readUnsignedShort() - 2
            if (length < 0) return false
            when (marker) {
                BASELINE -> frame.read(input, length)
                HUFFMAN -> readTables(input, length, tables)
                RESTART_INTERVAL -> {
                    if (length != 2) return false
                    restart = input.readUnsignedShort()
                }
                START_SCAN -> {
                    val scan = frame.scan(input, length, tables)
                    marker = if (scan != null && scan.components.all { it.dc != null && it.ac != null }) {
                        scan.read(ScanInput(stream, buffer), restart)
                    } else {
                        // Progressive scans and abbreviated JPEGs retain the container check.
                        stream.skipEntropy(buffer, maxOf(1L, scan?.minimumBytes ?: 0L))
                    }
                    scanned = true
                    continue
                }
                else -> input.skipFully(length.toLong())
            }
            marker = input.marker()
        }
        return scanned && frame.complete()
    }

    private fun readTables(input: DataInputStream, length: Int, tables: Array<HuffmanTable?>) {
        var remaining = length
        while (remaining > 0) {
            if (remaining < 17) throw EOFException()
            val id = input.readUnsignedByte()
            val counts = IntArray(16) { input.readUnsignedByte() }
            val symbols = counts.sum()
            if (id !in tables.indices || symbols !in 1..256 || remaining < 17 + symbols) throw EOFException()
            tables[id] = HuffmanTable(counts, ByteArray(symbols).also(input::readFully))
            remaining -= 17 + symbols
        }
    }

    private fun DataInputStream.marker(): Int {
        if (readUnsignedByte() != 0xff) throw EOFException()
        var marker = readUnsignedByte()
        while (marker == 0xff) marker = readUnsignedByte()
        return marker
    }

    private fun PushbackInputStream.skipEntropy(buffer: ByteArray, minimum: Long): Int {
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
                    1, in FIRST_RESTART..LAST_RESTART -> Unit
                    else -> {
                        if (bytes < minimum) throw EOFException()
                        unread(buffer, i + 1, count - i - 1)
                        return value
                    }
                }
                prefix = false
            }
        }
    }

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

        fun scan(input: DataInputStream, length: Int, tables: Array<HuffmanTable?>): Scan? {
            if (length < 4) throw EOFException()
            val count = input.readUnsignedByte()
            if (count == 0 || length != 4 + 2 * count) throw EOFException()
            if (width == 0 || height == 0) {
                input.skipFully((length - 1).toLong())
                return null
            }
            var xFactor = 1
            var yFactor = 1
            val components = Array(count) {
                val id = input.readUnsignedByte()
                val selector = input.readUnsignedByte()
                val x = sampling[id] shr 4
                val y = sampling[id] and 15
                if (x == 0 || scanned[id]) throw EOFException()
                scanned[id] = true
                if (count == 1) {
                    xFactor = x
                    yFactor = y
                }
                ScanComponent(tables[selector shr 4], tables[16 + (selector and 15)], if (count == 1) 1 else x * y)
            }
            if (input.readUnsignedByte() != 0 || input.readUnsignedByte() != 63 || input.readUnsignedByte() != 0) {
                throw EOFException()
            }
            val units = ceiling(width * xFactor, 8 * horizontal) * ceiling(height * yFactor, 8 * vertical)
            return Scan(units, components)
        }

        fun complete(): Boolean = height == 0 || sampling.indices.all { sampling[it] == 0 || scanned[it] }

        private fun ceiling(value: Int, divisor: Int): Int = (value + divisor - 1) / divisor
    }

    private data class ScanComponent(val dc: HuffmanTable?, val ac: HuffmanTable?, val blocks: Int)

    private class Scan(private val units: Int, val components: Array<ScanComponent>) {
        // Even a baseline block with no coefficients needs a DC and an AC Huffman bit.
        val minimumBytes get() = (units.toLong() * components.sumOf(ScanComponent::blocks) + 3) / 4

        fun read(input: ScanInput, restart: Int): Int {
            val dc = Array(components.size) { requireNotNull(components[it].dc) }
            val ac = Array(components.size) { requireNotNull(components[it].ac) }
            var nextRestart = if (restart != 0) restart else Int.MAX_VALUE
            var expected = FIRST_RESTART
            for (unit in 0 until units) {
                if (unit == nextRestart) {
                    if (input.marker() != expected) throw EOFException()
                    nextRestart += restart
                    expected = if (expected == LAST_RESTART) FIRST_RESTART else expected + 1
                }
                for (i in components.indices) repeat(components[i].blocks) { input.block(dc[i], ac[i]) }
            }
            var marker = input.marker()
            if (units == nextRestart && marker == expected) marker = input.marker()
            input.returnUnreadBytes()
            return marker
        }
    }

    private class ScanInput(private val stream: PushbackInputStream, private val buffer: ByteArray) {
        private var cursor = 0
        private var end = 0
        private var bits = 0
        private var available = 0
        private var nextMarker = -1

        private fun next(): Int {
            if (cursor == end) {
                end = stream.read(buffer)
                if (end <= 0) throw EOFException()
                cursor = 0
            }
            return buffer[cursor++].toInt() and 255
        }

        private fun afterPrefix(): Int {
            var value = next()
            while (value == 0xff) value = next()
            return value
        }

        private fun fill(count: Int) {
            while (available < count && nextMarker < 0) {
                val value = next()
                if (value == 0xff) {
                    val following = afterPrefix()
                    if (following != 0) {
                        nextMarker = following
                        return
                    }
                }
                bits = (bits shl 8) or value
                available += 8
            }
        }

        fun prefix(): Int {
            if (available < 8) fill(8)
            return if (available < 8) -1 else (bits ushr (available - 8)) and 255
        }

        fun skipPeeked(count: Int) {
            available -= count
        }

        fun skip(count: Int) {
            if (available < count) {
                fill(count)
                if (available < count) throw EOFException()
            }
            available -= count
        }

        fun readBit(): Int {
            if (available == 0) {
                fill(1)
                if (available == 0) throw EOFException()
            }
            available--
            return (bits ushr available) and 1
        }

        fun marker(): Int {
            bits = 0
            available = 0
            if (nextMarker >= 0) {
                val saved = nextMarker
                nextMarker = -1
                return saved
            }
            if (next() != 0xff) throw EOFException()
            return afterPrefix()
        }

        fun returnUnreadBytes() = stream.unread(buffer, cursor, end - cursor)

        fun block(dc: HuffmanTable, ac: HuffmanTable) {
            val category = dc.symbol(this)
            if (category > 11) throw EOFException()
            skip(category)
            var coefficient = 1
            while (coefficient < 64) {
                val symbol = ac.symbol(this)
                if (symbol == 0) return
                val size = symbol and 15
                if (size > 10 || size == 0 && symbol != 0xf0) throw EOFException()
                coefficient += (symbol shr 4) + 1
                if (coefficient > 64) throw EOFException()
                skip(size)
            }
        }
    }

    private class HuffmanTable(counts: IntArray, private val values: ByteArray) {
        private val maxima = IntArray(16) { -1 }
        private val offsets = IntArray(16)
        private val fast = IntArray(256)

        init {
            var code = 0
            var first = 0
            for ((length, count) in counts.withIndex()) {
                if (code + count > 1 shl (length + 1)) throw EOFException()
                if (count > 0) {
                    maxima[length] = code + count - 1
                    offsets[length] = first - code
                    if (length < 8) for (i in 0 until count) {
                        val remaining = 7 - length
                        val begin = (code + i) shl remaining
                        val symbol = values[first + i].toInt() and 255
                        fast.fill(((length + 1) shl 8) or symbol, begin, begin + (1 shl remaining))
                    }
                }
                code = (code + count) shl 1
                first += count
            }
        }

        fun symbol(input: ScanInput): Int {
            val prefix = input.prefix()
            if (prefix >= 0) {
                val packed = fast[prefix]
                if (packed != 0) {
                    input.skipPeeked(packed shr 8)
                    return packed and 255
                }
            }
            var code = 0
            for (length in maxima.indices) {
                code = (code shl 1) or input.readBit()
                if (code <= maxima[length]) return values[code + offsets[length]].toInt() and 255
            }
            throw EOFException()
        }
    }
}
