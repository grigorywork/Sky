package com.mss9ln.sky

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class ExportBytesTest {
    private val source = ByteArray(3 * DEFAULT_BUFFER_SIZE + 67) { (it * 23 + it / 31).toByte() }

    @Test
    fun recognizesCompleteAndPartialStreamsDespiteShortReads() {
        assertEquals(ExportBytesMatch.COMPLETE, compare(source))
        for (size in listOf(0, 7, DEFAULT_BUFFER_SIZE + 3, source.size - 1)) {
            assertEquals(ExportBytesMatch.PREFIX, compare(source.copyOf(size)))
        }
    }

    @Test
    fun preservesExternallyChangedAndExtendedStreams() {
        val edited = source.copyOf().apply { this[DEFAULT_BUFFER_SIZE + 20] = 9 }
        assertEquals(ExportBytesMatch.CHANGED, compare(edited))
        assertEquals(ExportBytesMatch.CHANGED, compare(source + byteArrayOf(7)))
    }

    private fun compare(bytes: ByteArray): ExportBytesMatch {
        val destination = object : ByteArrayInputStream(bytes) {
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                super.read(buffer, offset, minOf(length, 71))
        }
        return compareExportBytes(destination, source.inputStream())
    }
}
