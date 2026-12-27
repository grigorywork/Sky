package com.mss9ln.sky

import kotlin.math.roundToInt

internal class PaperLighting private constructor(
    private val columns: Int,
    private val rows: Int,
    private val brightness: IntArray,
) {
    fun illuminationSpread(other: PaperLighting): Int {
        require(columns == other.columns && rows == other.rows)
        val differences = IntArray(brightness.size) { other.brightness[it] - brightness[it] }
        differences.sort()
        val first = (differences.lastIndex * .1f).roundToInt()
        val last = (differences.lastIndex * .9f).roundToInt()
        return differences[last] - differences[first]
    }

    fun scale(width: Int, height: Int): RasterLighting {
        val horizontal = Array(rows) { FloatArray(width) }
        for (x in 0 until width) {
            val column = gridPosition(x, columns, width)
            val left = column.toInt()
            val right = minOf(left + 1, columns - 1)
            for (row in 0 until rows) {
                val start = brightness[row * columns + left]
                horizontal[row][x] = start + (brightness[row * columns + right] - start) * (column - left)
            }
        }
        return RasterLighting(horizontal, height)
    }

    class RasterLighting(private val levels: Array<FloatArray>, private val height: Int) {
        fun row(y: Int): RowLighting {
            val position = gridPosition(y, levels.size, height)
            val top = position.toInt()
            val bottom = minOf(top + 1, levels.lastIndex)
            return RowLighting(levels[top], levels[bottom], position - top)
        }
    }

    class RowLighting(private val upper: FloatArray, private val lower: FloatArray, private val fraction: Float) {
        operator fun get(x: Int): Float = upper[x] + (lower[x] - upper[x]) * fraction
    }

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

private fun gridPosition(pixel: Int, cells: Int, size: Int): Float =
    ((pixel + .5f) * cells / size - .5f).coerceIn(0f, cells - 1f)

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
