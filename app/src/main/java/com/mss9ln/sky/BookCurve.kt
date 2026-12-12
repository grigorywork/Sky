package com.mss9ln.sky

import kotlin.math.abs
import kotlin.math.sqrt

internal data class BookCurve(val offsets: List<Float>) {
    init {
        require(offsets.size == 8 && offsets.all { it in -0.16f..0.16f })
    }

    fun at(column: Float): Float {
        val index = (column * offsets.size - .5f).coerceIn(0f, offsets.lastIndex.toFloat())
        val left = index.toInt()
        return offsets[left] + (offsets[minOf(left + 1, offsets.lastIndex)] - offsets[left]) * (index - left)
    }
}

/** Registers the ink rows across strips, estimating vertical drift toward the spine. */
internal object BookCurvature {
    fun measure(light: IntArray, width: Int, height: Int, leftPage: Boolean): BookCurve? {
        if (width < 48 || height < 72) return null
        require(light.size == width * height)
        val bands = List(8) { strip -> rowSignal(light, width, height, strip) }
        val outside = if (leftPage) 0..2 else 5..7
        val reference = outside.maxBy { index -> bands[index].sumOf { (it * it).toDouble() } }
        val offsets = arrayOfNulls<Int>(bands.size)
        offsets[reference] = 0
        val maxShift = (height * .115f).toInt()
        val step = (height * .043f).toInt().coerceAtLeast(3)
        for (direction in listOf(-1, 1)) {
            var previous = 0
            var band = reference + direction
            while (band in bands.indices) {
                val candidates = (previous - step).coerceAtLeast(-maxShift)..(previous + step).coerceAtMost(maxShift)
                val scores = candidates.map { shift ->
                    shift to (correlation(bands[reference], bands[band], shift, maxShift) - .014f * abs(shift - previous))
                }
                val best = scores.maxBy { it.second }
                if (best.second > .55f) {
                    offsets[band] = best.first
                    previous = best.first
                }
                band += direction
            }
        }
        if (offsets.count { it != null } < 5) return null
        val valid = offsets.indices.filter { offsets[it] != null }
        val filled = List(offsets.size) { i ->
            val left = valid.lastOrNull { it <= i } ?: valid.first()
            val right = valid.firstOrNull { it >= i } ?: valid.last()
            val start = requireNotNull(offsets[left]).toFloat()
            val end = requireNotNull(offsets[right]).toFloat()
            if (left == right) start else start + (end - start) * (i - left) / (right - left)
        }
        if (filled.max() - filled.min() < 3f) return null
        val smoothed = filled.mapIndexed { i, value ->
            (filled[maxOf(0, i - 1)] + 2f * value + filled[minOf(filled.lastIndex, i + 1)]) / (4f * height)
        }
        return BookCurve(smoothed)
    }

    private fun rowSignal(light: IntArray, width: Int, height: Int, strip: Int): FloatArray {
        val left = strip * width / 8
        val right = (strip + 1) * width / 8
        val bins = IntArray(256)
        for (y in 0 until height) {
            for (x in left until right) bins[light[y * width + x]]++
        }
        var upper = (right - left) * height / 5
        val paper = (255 downTo 0).first { value ->
            upper -= bins[value]
            upper < 0
        }
        val rows = FloatArray(height) { y ->
            var ink = 0
            for (x in left until right) ink += (paper - light[y * width + x] - 25).coerceAtLeast(0)
            ink.toFloat() / (right - left)
        }
        return FloatArray(height) { y ->
            val from = maxOf(0, y - 6)
            val to = minOf(height - 1, y + 6)
            var baseline = 0f
            for (i in from..to) baseline += rows[i]
            rows[y] - baseline / (to - from + 1)
        }
    }

    private fun correlation(reference: FloatArray, candidate: FloatArray, shift: Int, margin: Int): Float {
        var overlap = 0f
        var firstEnergy = 0f
        var secondEnergy = 0f
        for (y in margin until reference.size - margin) {
            val a = reference[y]
            val b = candidate[y + shift]
            overlap += a * b
            firstEnergy += a * a
            secondEnergy += b * b
        }
        if (firstEnergy < 525f || secondEnergy < 525f) return 0f
        return overlap / sqrt(firstEnergy * secondEnergy)
    }
}
