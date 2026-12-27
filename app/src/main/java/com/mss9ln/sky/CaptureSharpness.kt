package com.mss9ln.sky

import kotlin.math.abs

internal fun hasSoftDocumentEdges(light: IntArray, width: Int, height: Int): Boolean {
    val insetX = maxOf(3, width / 10)
    val insetY = maxOf(3, height / 10)
    val strides = intArrayOf(1, width, width + 1, width - 1)
    val directions = Array(strides.size) { DirectionalEdges(inspectFaint = it < 2) }
    for (y in insetY until height - insetY step 2) {
        for (x in insetX until width - insetX step 2) {
            val center = y * width + x
            val quadrant = (if (y < height / 2) 0 else 2) + if (x < width / 2) 0 else 1
            for (direction in directions.indices) {
                val edges = directions[direction]
                val stride = strides[direction]
                val start = center - 3 * stride
                val span = abs(light[center + 3 * stride] - light[start])
                if (span < edges.minimumSpan) continue
                var previous = light[start]
                var total = 0
                var peak = 0
                for (offset in -2..3) {
                    val next = light[center + offset * stride]
                    val change = abs(next - previous)
                    total += change
                    peak = maxOf(peak, change)
                    previous = next
                }
                // A reversal usually crosses texture or noise instead of one edge.
                if (total - span > maxOf(8, span / 4)) continue
                edges.add(span, peak * 100 >= span * 38, quadrant)
            }
        }
    }
    val horizontal = directions[0]
    val vertical = directions[1]
    val count = horizontal.standard.count + vertical.standard.count
    val sharp = horizontal.standard.sharp + vertical.standard.sharp
    val bothSoft = horizontal.support >= 64 && vertical.support >= 64 && count >= 96 && sharp * 5 < count
    // An isolated fold or shadow usually has no corresponding text edges along the other axis.
    val diagonalSoft = horizontal.support >= 64 && vertical.support >= 64 &&
        (directions[2].isSoft() || directions[3].isSoft())
    // Strong blur can leave only faint edges. Require evidence along both axes to ignore folds and shadows.
    val faintSoft = horizontal.hasSoftFaintEdges() && vertical.hasSoftFaintEdges()
    return bothSoft || diagonalSoft || faintSoft || (vertical.support >= 64 && horizontal.isSoft()) ||
        (horizontal.support >= 64 && vertical.isSoft())
}

private class DirectionalEdges(inspectFaint: Boolean) {
    val minimumSpan = if (inspectFaint) 12 else 20
    var support = 0
        private set
    private val faint = if (inspectFaint) EdgeBand(15) else null
    private val broad = EdgeBand(24)
    val standard = EdgeBand(28)
    private val strong = EdgeBand(48)

    fun add(span: Int, sharp: Boolean, quadrant: Int) {
        faint?.add(span, sharp, quadrant)
        if (span < 20) return
        support++
        broad.add(span, sharp, quadrant)
        standard.add(span, sharp, quadrant)
        strong.add(span, sharp, quadrant)
    }

    fun isSoft() = strong.soft(96, 23) || standard.soft(96, 14) || broad.soft(60, 12)

    fun hasSoftFaintEdges() = faint?.soft(60, 12) == true
}

private class EdgeBand(private val contrast: Int) {
    var count = 0
        private set
    var sharp = 0
        private set
    private val quadrants = IntArray(4)

    fun add(span: Int, isSharp: Boolean, quadrant: Int) {
        if (span < contrast) return
        count++
        if (isSharp) sharp++
        quadrants[quadrant]++
    }

    fun soft(minimumEdges: Int, maximumSharpPercent: Int) =
        count >= minimumEdges && sharp * 100 < count * maximumSharpPercent && quadrants.count { it >= 12 } >= 2
}
