package com.mss9ln.sky

internal data class ToneAdjustments(val brightness: Int = 0, val contrast: Int = 0) {
    init {
        require(brightness in -60..60 && contrast in -60..60)
    }

    fun applyTo(original: FloatArray?): FloatArray? {
        if (this == Neutral) return original
        val result = original?.copyOf() ?: floatArrayOf(
            1f, 0f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        )
        val gain = 1f + contrast / 100f
        val offset = brightness * 1.1f + (1f - gain) * 128f
        for (row in 0..2) {
            for (column in 0..4) result[row * 5 + column] *= gain
            result[row * 5 + 4] += offset
        }
        return result
    }

    companion object {
        val Neutral = ToneAdjustments()
    }
}

internal data class PageSpot(val x: Float, val y: Float, val rx: Float, val ry: Float, val color: Int) {
    init {
        require(x in 0f..1f && y in 0f..1f && rx in 0f..1f && ry in 0f..1f && rx > 0f && ry > 0f)
    }

    fun rotate() = PageSpot(1f - y, x, ry, rx, color)
}
