package com.mss9ln.sky

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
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

    private fun decode(fixture: String): ByteArray = Base64.getDecoder().decode(fixture)

    private fun complete(bytes: ByteArray, mime: String): Boolean =
        ImageContainer.complete(temporary.newFile().apply { writeBytes(bytes) }, mime)

    private companion object {
        const val JPEG = "/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAP////////////////////////////////////////////////////////////" +
            "//////////////////////////wAALCAABAAEBAREA/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAA" +
            "AgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3OD" +
            "k6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLD" +
            "xMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/9oACAEBAAA/AH1//9k="
        const val PNG = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAAAAAA6fptVAAAACklEQVR4nGPYAgAAtgC1GKYl5AAAAABJRU5ErkJggg=="
        const val WEBP = "UklGRh4AAABXRUJQVlA4TBEAAAAvAAAAAAdQhjKUof+BiOh/AAA="
    }
}
