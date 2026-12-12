package com.mss9ln.sky

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

class CameraPhotoTest {
    @Test
    fun `cropped planar data keeps the luma and chroma coordinates aligned`() {
        val luma = ByteBuffer.wrap(byteArrayOf(
            1, 2, 3, 4, 0, 0,
            5, 6, 7, 8, 0, 0,
            9, 10, 11, 12, 0, 0,
            13, 14, 15, 16,
        ))
        val u = ByteBuffer.wrap(byteArrayOf(21, 22, 0, 23, 24))
        val v = ByteBuffer.wrap(byteArrayOf(31, 32, 0, 33, 34))
        val planes = listOf(YuvPlane(luma, 6, 1), YuvPlane(u, 3, 1), YuvPlane(v, 3, 1))

        assertArrayEquals(byteArrayOf(11, 12, 15, 16, 34, 24), toNv21(planes, YuvArea(2, 2, 2, 2)))
    }

    @Test
    fun `shared chroma buffers can end before the final stride byte`() {
        val luma = ByteArray(16) { (it + 1).toByte() }
        val interleaved = ByteBuffer.wrap(byteArrayOf(31, 21, 32, 22, 33, 23, 34, 24))
        val u = interleaved.duplicate().apply { position(1) }
        val v = interleaved.duplicate().apply { limit(7) }
        val planes = listOf(YuvPlane(ByteBuffer.wrap(luma), 4, 1), YuvPlane(u, 4, 2), YuvPlane(v, 4, 2))

        assertArrayEquals(luma + interleaved.array(), toNv21(planes, YuvArea(0, 0, 4, 4)))
        assertEquals(1, u.position())
        assertEquals(0, v.position())
        assertEquals(7, v.limit())
    }
}
