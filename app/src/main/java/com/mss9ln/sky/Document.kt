package com.mss9ln.sky

import java.util.UUID

internal data class Contrast(val gain: Float, val bias: Float)

internal enum class PageFilter(val label: String) {
    ORIGINAL("Оригинал"), AUTO("Авто"), GRAY("Серый"), MONO("Ч/Б");

    fun colorMatrix(contrast: Contrast? = null): FloatArray? = when (this) {
        ORIGINAL -> null
        AUTO -> contrast?.let { (gain, bias) ->
            floatArrayOf(
                gain, 0f, 0f, 0f, bias,
                0f, gain, 0f, 0f, bias,
                0f, 0f, gain, 0f, bias,
                0f, 0f, 0f, 1f, 0f,
            )
        }
        GRAY -> luminance(1f, 0f)
        MONO -> luminance(255f, -155f * 255f)
    }

    private fun luminance(contrast: Float, bias: Float): FloatArray {
        val red = 0.299f * contrast
        val green = 0.587f * contrast
        val blue = 0.114f * contrast
        return floatArrayOf(
            red, green, blue, 0f, bias,
            red, green, blue, 0f, bias,
            red, green, blue, 0f, bias,
            0f, 0f, 0f, 1f, 0f,
        )
    }
}

internal data class Crop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    init {
        require(left >= 0f && right <= 1f && left < right)
        require(top >= 0f && bottom <= 1f && top < bottom)
    }

    fun rotateClockwise() = Crop(1f - bottom, left, 1f - top, right)

    companion object {
        val Full = Crop()
    }
}

internal data class Page(
    val source: String,
    val pdfIndex: Int? = null,
    val id: String = UUID.randomUUID().toString(),
    val turns: Int = 0,
    val crop: Crop = Crop.Full,
    val filter: PageFilter = PageFilter.ORIGINAL,
    val region: Crop = Crop.Full,
) {
    val preservesPdf get() = pdfIndex != null && region == Crop.Full && crop == Crop.Full && filter == PageFilter.ORIGINAL

    fun rotate() = copy(turns = (turns + 1) % 4, crop = crop.rotateClockwise())
}

internal fun capturedPages(source: String, book: Boolean): List<Page> = if (book) {
    listOf(Page(source, region = Crop(right = .5f)), Page(source, region = Crop(left = .5f)))
} else {
    listOf(Page(source))
}
