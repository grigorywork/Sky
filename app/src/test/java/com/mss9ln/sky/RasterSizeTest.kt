package com.mss9ln.sky

import org.junit.Assert.assertEquals
import org.junit.Test

class RasterSizeTest {
    @Test
    fun `rounding the short side cannot exceed the raster budget`() {
        assertEquals(RasterSize(1598, 5004), rasterSize(1886.0, 5904.0, 5904, allowUpscale = false))
        assertEquals(RasterSize(5004, 1598), rasterSize(5904.0, 1886.0, 5904, allowUpscale = false))
    }

    @Test
    fun `a narrow scan already within the budget keeps its original size`() {
        assertEquals(RasterSize(1512, 4032), rasterSize(1512.0, 4032.0, 4096, allowUpscale = false))
    }
}
