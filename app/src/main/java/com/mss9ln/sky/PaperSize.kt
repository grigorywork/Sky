package com.mss9ln.sky

internal enum class PaperSize(private val widthMm: Int, private val heightMm: Int) {
    A5(148, 210),
    A4(210, 297),
    A3(297, 420),
    A2(420, 594),
    A1(594, 841),
    A0(841, 1189);

    fun points(landscape: Boolean): PaperBounds {
        val width = widthMm * 72f / 25.4f
        val height = heightMm * 72f / 25.4f
        return if (landscape) PaperBounds(height, width) else PaperBounds(width, height)
    }

    companion object {
        fun stored(value: String?) = entries.firstOrNull { it.name == value }
    }
}

internal data class PaperBounds(val width: Float, val height: Float) {
    fun fit(contentWidth: Float, contentHeight: Float): PaperPlacement {
        val scale = minOf(width / contentWidth, height / contentHeight)
        return PaperPlacement(
            scale,
            (width - contentWidth * scale) / 2f,
            (height - contentHeight * scale) / 2f,
        )
    }
}

internal data class PaperPlacement(val scale: Float, val x: Float, val y: Float)
