package com.mss9ln.sky

import java.util.UUID

internal enum class PageFilter(val label: String) {
    ORIGINAL("Оригинал"), AUTO("Авто"), GRAY("Серый"), MONO("Ч/Б");

    fun colorMatrix(gain: Float = 1f): FloatArray? = when (this) {
        ORIGINAL -> null
        AUTO -> if (gain <= 1f) null else {
            floatArrayOf(
                gain, 0f, 0f, 0f, 0f,
                0f, gain, 0f, 0f, 0f,
                0f, 0f, gain, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            )
        }
        GRAY, MONO -> floatArrayOf(
            .299f, .587f, .114f, 0f, 0f,
            .299f, .587f, .114f, 0f, 0f,
            .299f, .587f, .114f, 0f, 0f,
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
        val LeftHalf = Crop(right = .5f)
        val RightHalf = Crop(left = .5f)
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
    val paperSize: PaperSize? = null,
    val perspective: PageQuad? = null,
    val tones: ToneAdjustments = ToneAdjustments.Neutral,
    val spots: List<PageSpot> = emptyList(),
    val bookCurve: BookCurve? = null,
    val marks: List<PageMark> = emptyList(),
) {
    val hasPixelEdits get() = perspective != null || filter != PageFilter.ORIGINAL ||
        tones != ToneAdjustments.Neutral || spots.isNotEmpty() || bookCurve != null

    val preservesPdf get() = pdfIndex != null && region == Crop.Full && crop == Crop.Full && !hasPixelEdits

    fun rotate() = copy(
        turns = (turns + 1) % 4,
        crop = crop.rotateClockwise(),
        perspective = perspective?.rotate(),
        spots = spots.map(PageSpot::rotate),
        marks = marks.map(PageMark::rotate),
    )
}

internal fun capturedPages(source: String, book: Boolean): List<Page> = if (book) {
    listOf(Page(source, region = Crop.LeftHalf), Page(source, region = Crop.RightHalf))
} else {
    listOf(Page(source))
}

internal fun completePhotoSources(pages: List<Page>): Set<String> = pages.asSequence()
    .filter { it.pdfIndex == null && !it.hasPixelEdits && it.crop == Crop.Full && it.marks.isEmpty() }
    .groupBy(Page::source, Page::region)
    .filterValues { Crop.Full in it || (Crop.LeftHalf in it && Crop.RightHalf in it) }
    .keys

// Only originals no longer referenced by any page may be discarded after Undo expires.
internal fun List<Page>.sourcesRemovedBy(result: List<Page>): Set<String> =
    mapTo(mutableSetOf(), Page::source) - result.mapTo(mutableSetOf(), Page::source)

internal fun List<Page>.withPagesAfter(anchor: String?, added: List<Page>): List<Page> {
    if (anchor == null) return this + added
    val position = indexOfFirst { it.id == anchor }
    if (position == -1) return this + added
    val split = position + 1
    return subList(0, split) + added + subList(split, size)
}
