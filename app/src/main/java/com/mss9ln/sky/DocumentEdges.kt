package com.mss9ln.sky

import kotlin.math.abs
import kotlin.math.hypot

internal data class PageCorner(val x: Float, val y: Float) {
    init {
        require(x in 0f..1f && y in 0f..1f)
    }

    fun rotate() = PageCorner(1f - y, x)
}

internal data class PageQuad(
    val topLeft: PageCorner,
    val topRight: PageCorner,
    val bottomRight: PageCorner,
    val bottomLeft: PageCorner,
) {
    val corners get() = listOf(topLeft, topRight, bottomRight, bottomLeft)

    init {
        val points = corners
        require(points.indices.all { i ->
            val a = points[i]
            val b = points[(i + 1) % points.size]
            val c = points[(i + 2) % points.size]
            (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x) > .0001f
        })
    }

    fun rotate() = PageQuad(bottomLeft.rotate(), topLeft.rotate(), topRight.rotate(), bottomRight.rotate())

    fun near(other: PageQuad): Boolean = corners.zip(other.corners).all { (a, b) ->
        abs(a.x - b.x) < .027f && abs(a.y - b.y) < .027f
    }
}

/** Finds a fully visible, high-contrast sheet in a reduced luminance frame. */
internal object DocumentEdges {
    private data class Pixel(val x: Int, val y: Int)

    fun find(light: IntArray, width: Int, height: Int): PageQuad? =
        Workspace().find(light, width, height)

    class Workspace {
        private var queue = IntArray(0)
        private var visited = BooleanArray(0)
        private val neighbors = IntArray(4)
        private val histogram = IntArray(256)

        fun find(light: IntArray, width: Int, height: Int): PageQuad? {
            if (width < 16 || height < 16) return null
            require(light.size == width * height)
            histogram.fill(0)
            for (value in light) histogram[value]++
            val threshold = separation(histogram, light.size, minimumContrast = 18) ?: return null
            if (queue.size == light.size) {
                visited.fill(false)
            } else {
                queue = IntArray(light.size)
                visited = BooleanArray(light.size)
            }
            findOutline(light, width, height, threshold, queue, visited, neighbors)?.let { return it }

            // Dark print can dominate the first threshold on a table close to the paper's tone.
            val inkSamples = light.size * 15 / 100
            var remaining = inkSamples
            for (level in histogram.indices) {
                val discard = minOf(histogram[level], remaining)
                histogram[level] -= discard
                remaining -= discard
                if (remaining == 0) break
            }
            val paperThreshold = separation(histogram, light.size - inkSamples, minimumContrast = 9)
            // Require a distinct brighter threshold before attempting the weaker contour.
            if (paperThreshold == null || paperThreshold < threshold + 15) return null

            visited.fill(false)
            return findOutline(
                light, width, height, paperThreshold, queue, visited, neighbors, consistentDirection = true,
            )
        }
    }

    private fun findOutline(
        light: IntArray,
        width: Int,
        height: Int,
        threshold: Int,
        queue: IntArray,
        visited: BooleanArray,
        neighbors: IntArray,
        consistentDirection: Boolean = false,
    ): PageQuad? {
        var best: List<Pixel>? = null
        var bestArea = 0f
        for (bright in listOf(true, false)) {
            for (start in light.indices) {
                if (visited[start] || (light[start] > threshold) != bright) continue
                var head = 0
                var tail = 1
                var hitsBorder = false
                queue[0] = start
                visited[start] = true
                val outline = mutableListOf<Pixel>()
                while (head < tail) {
                    val index = queue[head++]
                    val x = index % width
                    val y = index / width
                    if (x == 0 || y == 0 || x == width - 1 || y == height - 1) hitsBorder = true
                    var interior = true
                    var count = 0
                    if (x > 0) neighbors[count++] = index - 1
                    if (x < width - 1) neighbors[count++] = index + 1
                    if (y > 0) neighbors[count++] = index - width
                    if (y < height - 1) neighbors[count++] = index + width
                    for (i in 0 until count) {
                        val neighbor = neighbors[i]
                        if ((light[neighbor] > threshold) != bright) interior = false
                        else if (!visited[neighbor]) {
                            visited[neighbor] = true
                            queue[tail++] = neighbor
                        }
                    }
                    if (!interior && !hitsBorder) outline.add(Pixel(x, y))
                }
                if (hitsBorder || tail < light.size * .13f || outline.size < 4) continue
                val hull = hull(outline)
                if (hull.size < 4) continue
                val outlineArea = area(hull)
                val quad = quadrilateral(hull)
                val quadArea = area(quad)
                val shortest = quad.indices.minOf { i ->
                    val a = quad[i]
                    val b = quad[(i + 1) % quad.size]
                    hypot((a.x - b.x).toFloat(), (a.y - b.y).toFloat())
                }
                if (quadArea > bestArea && quadArea >= outlineArea * .86f &&
                    tail / quadArea in .68f..1.17f && shortest > minOf(width, height) * .18f
                ) {
                    best = quad
                    bestArea = quadArea
                }
            }
        }
        val corners = best ?: return null
        val start = corners.indices.minBy { index -> corners[index].x + corners[index].y }
        val ordered = List(4) { i ->
            val point = corners[(start + i) % corners.size]
            PageCorner(point.x / (width - 1f), point.y / (height - 1f))
        }
        val shape = runCatching { PageQuad(ordered[0], ordered[1], ordered[2], ordered[3]) }.getOrNull() ?: return null
        return PageEdgeRefinement(light, width, height).refine(shape, consistentDirection)
    }

    private fun separation(bins: IntArray, count: Int, minimumContrast: Int): Int? {
        var sum = 0L
        for (level in bins.indices) sum += bins[level].toLong() * level
        var darkCount = 0
        var darkSum = 0L
        var bestScore = 0.0
        var result: Int? = null
        for (level in 0 until 255) {
            darkCount += bins[level]
            darkSum += bins[level].toLong() * level
            val brightCount = count - darkCount
            if (darkCount < count / 20 || brightCount < count / 20) continue
            val contrast = (sum - darkSum).toDouble() / brightCount - darkSum.toDouble() / darkCount
            val score = darkCount.toDouble() * brightCount * contrast * contrast
            if (contrast >= minimumContrast && score > bestScore) {
                bestScore = score
                result = level
            }
        }
        return result
    }

    private fun hull(outline: List<Pixel>): List<Pixel> {
        val ordered = outline.sortedWith(compareBy(Pixel::x, Pixel::y))
        fun half(points: Iterable<Pixel>): List<Pixel> {
            val boundary = mutableListOf<Pixel>()
            for (point in points) {
                while (boundary.size > 1 && cross(boundary[boundary.lastIndex - 1], boundary.last(), point) <= 0) {
                    boundary.removeAt(boundary.lastIndex)
                }
                boundary.add(point)
            }
            return boundary.dropLast(1)
        }
        return half(ordered) + half(ordered.asReversed())
    }

    private fun quadrilateral(boundary: List<Pixel>): List<Pixel> {
        val corners = boundary.toMutableList()
        while (corners.size > 4) {
            val discard = corners.indices.minBy { i ->
                val previous = corners[(i + corners.lastIndex) % corners.size]
                val next = corners[(i + 1) % corners.size]
                abs(cross(previous, corners[i], next))
            }
            corners.removeAt(discard)
        }
        return corners
    }

    private fun area(points: List<Pixel>): Float = abs(points.indices.sumOf { i ->
        val a = points[i]
        val b = points[(i + 1) % points.size]
        a.x * b.y - a.y * b.x
    }) / 2f

    private fun cross(a: Pixel, b: Pixel, c: Pixel) =
        (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)
}
