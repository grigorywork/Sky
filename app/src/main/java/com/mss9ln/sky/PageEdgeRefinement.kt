package com.mss9ln.sky

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal class PageEdgeRefinement(private val light: IntArray, private val width: Int, private val height: Int) {
    private data class Point(val x: Double, val y: Double) {
        fun offset(dx: Double, dy: Double) = Point(x + dx, y + dy)
    }

    private data class Side(val from: Point, val to: Point) {
        val dx get() = to.x - from.x
        val dy get() = to.y - from.y
        val length get() = hypot(dx, dy)
        fun at(fraction: Double) = from.offset(dx * fraction, dy * fraction)
    }

    private data class Sample(val fraction: Double, val offset: Double)

    fun refine(shape: PageQuad, consistentDirection: Boolean): PageQuad? {
        val corners = pixels(shape)
        val edges = sides(corners)
        val directions = edges.map { edgeDirection(it) ?: return null }
        if (consistentDirection && directions.any { it != directions.first() }) return null
        val fitted = edges.mapIndexed { index, side -> fitSide(side, directions[index]) }
        val corrected = fitted.indices.map { index ->
            val point = intersection(fitted[(index + 3) % 4], fitted[index])
            val prior = corners[index]
            if (point.x !in 1.0..(width - 2.0) || point.y !in 1.0..(height - 2.0) ||
                hypot(point.x - prior.x, point.y - prior.y) > 9.0
            ) return shape
            PageCorner((point.x / (width - 1)).toFloat(), (point.y / (height - 1)).toFloat())
        }
        val improved = try {
            PageQuad(corrected[0], corrected[1], corrected[2], corrected[3])
        } catch (_: IllegalArgumentException) {
            return shape
        }
        return if (sides(pixels(improved)).all { edgeDirection(it) != null }) improved else shape
    }

    private fun pixels(shape: PageQuad) = shape.corners.map {
        Point((it.x * (width - 1)).toDouble(), (it.y * (height - 1)).toDouble())
    }

    private fun sides(corners: List<Point>) = corners.indices.map { Side(corners[it], corners[(it + 1) % corners.size]) }

    private fun edgeDirection(side: Side): Int? {
        val length = side.length
        val nx = -side.dy / length
        val ny = side.dx / length
        val near = IntArray(12)
        val far = IntArray(12)
        for (i in near.indices) {
            val point = side.at(.18 + .64 * (i + .5) / near.size)
            val outside = intensity(point, nx, ny, -2.25)
            val inner = intensity(point, nx, ny, 1.5) - outside
            val border = intensity(point, nx, ny, .25) - outside
            // Printed strokes near an edge can obscure the deeper sample.
            near[i] = if (abs(border) > abs(inner)) border else inner
            far[i] = intensity(point, nx, ny, 5.5) - intensity(point, nx, ny, -5.5)
        }
        near.sort()
        far.sort()
        val closeContrast = abs(near[near.size / 2])
        val overallContrast = abs(far[far.size / 2])
        // Long gradients can be shadows. A sheet needs a local transition along every side.
        if (closeContrast < 10 || closeContrast < .55f * overallContrast) return null
        return if (near[near.size / 2] > 0) 1 else -1
    }

    private fun fitSide(side: Side, direction: Int): Side {
        val length = side.length
        val dx = side.dx / length
        val dy = side.dy / length
        val nx = -dy
        val ny = dx
        val samples = mutableListOf<Sample>()
        for (i in 0 until 16) {
            val fraction = .13 + .74 * (i + .5) / 16
            val point = side.at(fraction)
            var best = 0.0
            var offset = 0
            for (normal in -4..4) {
                var gradient = 0
                for (along in -1..1) {
                    val sample = point.offset(along * dx, along * dy)
                    gradient += intensity(sample, nx, ny, normal + 1.0) - intensity(sample, nx, ny, normal - 1.0)
                }
                // Follow the paper edge and ignore the opposite transition at ink strokes.
                val strength = gradient * direction / 3.0 - abs(normal) * .6
                if (strength > best) {
                    best = strength
                    offset = normal
                }
            }
            if (best >= 9) samples.add(Sample(fraction, offset.toDouble()))
        }
        if (samples.size < 7) return side
        // Median estimates tolerate breaks in an edge and small patches of stronger contrast.
        val slopes = mutableListOf<Double>()
        for (i in samples.indices) {
            val first = samples[i]
            for (j in i + 1 until samples.size) {
                val second = samples[j]
                val spacing = second.fraction - first.fraction
                if (spacing >= .25) slopes.add((second.offset - first.offset) / spacing)
            }
        }
        if (slopes.isEmpty()) return side
        slopes.sort()
        val slope = slopes[slopes.size / 2]
        val intercepts = samples.map { it.offset - slope * it.fraction }.sorted()
        val start = intercepts[intercepts.size / 2]
        val end = start + slope
        if (maxOf(abs(start), abs(end)) > 7) return side
        return Side(side.from.offset(nx * start, ny * start), side.to.offset(nx * end, ny * end))
    }

    private fun intersection(first: Side, second: Side): Point {
        val determinant = first.dx * second.dy - first.dy * second.dx
        if (abs(determinant) < .1) return first.to
        val fraction = ((second.from.x - first.from.x) * second.dy - (second.from.y - first.from.y) * second.dx) / determinant
        return first.at(fraction)
    }

    private fun intensity(point: Point, nx: Double, ny: Double, offset: Double): Int {
        val x = (point.x + nx * offset).roundToInt().coerceIn(0, width - 1)
        val y = (point.y + ny * offset).roundToInt().coerceIn(0, height - 1)
        return light[y * width + x]
    }
}
