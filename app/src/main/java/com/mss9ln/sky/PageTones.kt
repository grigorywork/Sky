package com.mss9ln.sky

import kotlin.math.roundToInt

internal class PaperLighting private constructor(
    private val columns: Int,
    private val rows: Int,
    private val brightness: IntArray,
) {
    fun at(x: Int, y: Int, width: Int, height: Int): Float {
        val column = ((x + .5f) * columns / width - .5f).coerceIn(0f, columns - 1f)
        val row = ((y + .5f) * rows / height - .5f).coerceIn(0f, rows - 1f)
        val left = column.toInt()
        val top = row.toInt()
        val right = minOf(left + 1, columns - 1)
        val bottom = minOf(top + 1, rows - 1)
        val upper = interpolate(brightness[top * columns + left], brightness[top * columns + right], column - left)
        val lower = interpolate(brightness[bottom * columns + left], brightness[bottom * columns + right], column - left)
        return upper + (lower - upper) * (row - top)
    }

    private fun interpolate(start: Int, end: Int, fraction: Float) = start + (end - start) * fraction

    companion object {
        fun estimate(samples: IntArray, width: Int, height: Int): PaperLighting {
            val columns = (width / 6).coerceIn(1, 8)
            val rows = (height / 6).coerceIn(1, 8)
            val levels = IntArray(columns * rows)
            val bins = IntArray(256)
            for (row in 0 until rows) {
                val top = row * height / rows
                val bottom = (row + 1) * height / rows
                for (column in 0 until columns) {
                    val left = column * width / columns
                    val right = (column + 1) * width / columns
                    bins.fill(0)
                    for (y in top until bottom) {
                        for (x in left until right) bins[samples[y * width + x]]++
                    }
                    levels[row * columns + column] = percentile(bins, (right - left) * (bottom - top), .8f)
                }
            }
            return PaperLighting(columns, rows, levels)
        }
    }
}

internal fun documentGray(intensity: Int, paper: Float): Int {
    val gain = (244f / paper.coerceAtLeast(1f)).coerceIn(1f, 1.65f)
    val normalized = (intensity * gain).coerceAtMost(255f)
    // Lift midtones gently while keeping the tone curve continuous around ink and shadows.
    val lift = .20f * normalized * (255f - normalized) / 255f
    return (normalized + lift).roundToInt().coerceIn(0, 255)
}

internal fun automaticColorGain(samples: IntArray): Float {
    val bins = IntArray(256)
    for (sample in samples) bins[sample]++
    val highlight = percentile(bins, samples.size, .92f)
    return (246f / highlight.coerceAtLeast(1)).coerceIn(1f, 1.2f)
}

private fun percentile(histogram: IntArray, total: Int, fraction: Float): Int {
    var count = ((total - 1) * fraction).roundToInt()
    return histogram.indexOfFirst { occurrences ->
        count -= occurrences
        count < 0
    }.coerceAtLeast(0)
}
