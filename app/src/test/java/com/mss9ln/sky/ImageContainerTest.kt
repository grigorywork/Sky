package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64

class ImageContainerTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun jpegNeedsBothScanDataAndAnEndMarker() {
        val jpeg = decode(JPEG)
        assertTrue(complete(jpeg, "image/jpeg"))
        assertFalse(complete(jpeg.copyOf(jpeg.size - 2), "image/jpeg"))
        val scanStart = 328
        assertFalse(complete(jpeg.copyOf(scanStart) + jpeg.takeLast(2).toByteArray(), "image/jpeg"))
    }

    @Test
    fun baselineJpegRejectsAnEndMarkerBeforeTheLastBlock() {
        val jpeg = decode(TWO_JPEG_BLOCKS)
        assertTrue(complete(jpeg, "image/jpeg"))
        // The last entropy byte is two four-bit blocks. Replace the second block with padding.
        val beforeEndMarker = jpeg.size - 3
        jpeg[beforeEndMarker] = 0x0f
        assertFalse(complete(jpeg, "image/jpeg"))
    }

    @Test
    fun readsTheJpegFrameComponentsForPdfColorSpace() {
        val grayscale = temporary.newFile().apply { writeBytes(decode(JPEG)) }
        assertEquals(1, JpegContainer.components(grayscale))

        val progressiveHeader = ByteArrayOutputStream().apply {
            DataOutputStream(this).use { output ->
                output.writeShort(0xffd8)
                output.writeShort(0xffe1)
                output.writeShort(6)
                output.writeInt(0xffc00011.toInt())
                output.writeShort(0xffc2)
                output.writeShort(17)
                output.writeByte(8)
                output.writeShort(16)
                output.writeShort(24)
                output.writeByte(3)
                for (component in 1..3) {
                    output.writeByte(component)
                    output.writeByte(0x11)
                    output.writeByte(0)
                }
            }
        }.toByteArray()
        val rgb = temporary.newFile().apply { writeBytes(progressiveHeader) }
        assertEquals(3, JpegContainer.components(rgb))
        rgb.writeBytes(progressiveHeader.copyOf(progressiveHeader.size - 10))
        assertNull(JpegContainer.components(rgb))
    }

    @Test
    fun pngChecksThePixelChunkChecksum() {
        val png = decode(PNG)
        assertTrue(complete(png, "image/png"))
        val pixelChunkStart = 41
        png[pixelChunkStart] = (png[pixelChunkStart].toInt() xor 1).toByte()
        assertFalse(complete(png, "image/png"))
    }

    @Test
    fun webpRequiresTheDeclaredRiffData() {
        val webp = decode(WEBP)
        assertTrue(complete(webp, "image/webp"))
        assertFalse(complete(webp.copyOf(webp.size - 4), "image/webp"))
    }

    @Test
    fun heicRequiresImageDataWithinTheDeclaredSize() {
        val type = box("ftyp", "heic".toByteArray() + ByteArray(4))
        val heic = type + box("free", byteArrayOf(1)) + box("mdat", byteArrayOf(1, 2, 3), extended = true)
        assertTrue(complete(heic, "image/heic"))
        assertFalse(complete(heic.copyOf(heic.size - 1), "image/heif"))
        assertFalse(complete(type + box("meta", ByteArray(4)), "image/heic"))
    }

    @Test
    fun avifCanStoreItsImageDataInsideMetadata() {
        val type = box("ftyp", "avif".toByteArray() + ByteArray(4))
        val metadata = box("meta", ByteArray(4) + box("idat", byteArrayOf(1, 2)))
        assertTrue(complete(type + metadata, "image/avif"))
        assertFalse(complete(type + metadata + byteArrayOf(1, 2, 3), "image/avif"))
    }

    private fun box(tag: String, data: ByteArray, extended: Boolean = false): ByteArray =
        ByteArrayOutputStream().apply {
            DataOutputStream(this).use { output ->
                output.writeInt(if (extended) 1 else data.size + 8)
                output.writeBytes(tag)
                if (extended) output.writeLong(data.size + 16L)
                output.write(data)
            }
        }.toByteArray()

    private fun decode(fixture: String): ByteArray = Base64.getDecoder().decode(fixture)

    private fun complete(bytes: ByteArray, mime: String): Boolean =
        ImageContainer.complete(temporary.newFile().apply { writeBytes(bytes) }, mime)

    private companion object {
        const val TWO_JPEG_BLOCKS = "/9j/2wBDAAEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEB" +
            "AQH/wAALCAAIABABAREA/8QAJgAAAQAAAAAAAAAAAAAAAAAAABAAAQAAAAAAAAAAAAAAAAAAAP/aAAgBAQAAPwAA/9k="
        const val JPEG = "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP////////////////////////////////////////////////////////////" +
            "//////////////////////////wAALCAABAAEBAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAA" +
            "AgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3OD" +
            "k6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLD" +
            "xMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEBAAA/AH1//9k="
        const val PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGPYAgAAtgC1GKYl5AAAAABJRU5ErkJggg=="
        const val WEBP = "UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAdQhjKUof+BiOh/AAA="
    }
}
