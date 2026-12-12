package com.mss9ln.sky

import kotlin.math.abs

internal fun hasSoftDocumentEdges(light: IntArray, width: Int, height: Int): Boolean {
    val insetX = maxOf(3, width / 10)
    val insetY = maxOf(3, height / 10)
    val strides = intArrayOf(1, width)
    var edges = 0
    var sharp = 0
    for (y in insetY until height - insetY step 2) {
        for (x in insetX until width - insetX step 2) {
            val center = y * width + x
            for (stride in strides) {
                val start = center - 3 * stride
                val span = abs(light[center + 3 * stride] - light[start])
                if (span < 28) continue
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
                edges++
                if (peak * 100 >= span * 38) sharp++
            }
        }
    }
    return edges >= 96 && sharp * 5 < edges
}
