package com.mss9ln.sky

import kotlin.math.abs
import kotlin.math.roundToInt

private const val CONTENT_PATCHES = 12
private const val SAMPLES_PER_SIDE = 4
private const val PAGE_GRID_SIDE = CONTENT_PATCHES * SAMPLES_PER_SIDE
private const val DOCUMENT_INSET = .035f
private const val MATCH_RADIUS = 2
private const val MATCH_TOLERANCE = 36
private const val LAYOUT_CHANGE_PATCHES = 14
private const val MAX_LAYOUT_DIFFERENCE_PERCENT = 42
private const val FRAME_CONTRAST_TOLERANCE = 14

internal class CaptureSample private constructor(
    val outline: PageQuad?,
    val tones: IntArray,
    private val contrast: IntArray,
    private val pageLight: IntArray,
    private val frameWidth: Int,
    private val frameContrast: ByteArray,
) {
    fun isStableSince(previous: CaptureSample): Boolean {
        val own = outline ?: return false
        val other = previous.outline ?: return false
        return own.near(other) && tones.indices.sumOf { abs(tones[it] - previous.tones[it]) } < 7 * tones.size
    }

    fun samePage(other: CaptureSample): Boolean {
        if (outline == null || other.outline == null) return false
        var changed = 0
        var largeChange = false
        for (index in contrast.indices) {
            val difference = abs(contrast[index] - other.contrast[index])
            if (difference > 30) changed++
            if (difference >= 80) largeChange = true
        }
        if (changed < 3 && !largeChange) return true
        // A slightly different outline can shift tiny text across the page sampling grid.
        // Confirm a stationary scene in viewfinder coordinates before accepting new strokes.
        if (frameWidth == other.frameWidth && frameContrast.size == other.frameContrast.size &&
            outline.near(other.outline) && frameContrast.indices.all {
                abs(frameContrast[it] - other.frameContrast[it]) <= FRAME_CONTRAST_TOLERANCE
            }
        ) return true
        if (haveDifferentStrokes(pageLight, other.pageLight)) return samePageUnderShadow(pageLight, other.pageLight)
        return changed < LAYOUT_CHANGE_PATCHES || hasMatchingLayout(pageLight, other.pageLight)
    }

    companion object {
        fun from(
            light: IntArray,
            width: Int,
            height: Int,
            workspace: DocumentEdges.Workspace = DocumentEdges.Workspace(),
        ): CaptureSample {
            val outline = workspace.find(light, width, height)
            val tones = IntArray(64) { index ->
                val x = ((2 * (index % 8) + 1) * width / 16).coerceAtMost(width - 1)
                val y = ((2 * (index / 8) + 1) * height / 16).coerceAtMost(height - 1)
                light[y * width + x]
            }
            if (outline == null) return CaptureSample(null, tones, IntArray(0), IntArray(0), width, ByteArray(0))
            val pageLight = samplePage(light, width, height, outline)
            return CaptureSample(
                outline, tones, pageContrast(pageLight), pageLight, width, frameContrast(light, width, height),
            )
        }
    }
}

// Average 2x2 viewfinder cells to absorb noise. Relative horizontal and vertical contrast
// is stable when exposure changes or a soft shadow moves. A local change must still
// reject the match, even if it is only a single printed correction.
private fun frameContrast(light: IntArray, width: Int, height: Int): ByteArray {
    val result = ByteArray((width / 2) * (height / 2) * 2)
    val above = IntArray(width / 2)
    // Scale signed Michelson contrast to one byte. Below level 32, limit noise amplification.
    fun relative(a: Int, b: Int) = (127 * (a - b) / maxOf(a + b, 256)).toByte()
    var i = 0
    for (y in 0 until height - 1 step 2) {
        var left = 0
        for (x in 0 until width - 1 step 2) {
            val p = y * width + x
            val cell = light[p] + light[p + 1] + light[p + width] + light[p + width + 1]
            result[i++] = if (x == 0) 0 else relative(cell, left)
            result[i++] = if (y == 0) 0 else relative(cell, above[x / 2])
            left = cell
            above[x / 2] = cell
        }
    }
    return result
}

private fun samplePage(light: IntArray, width: Int, height: Int, outline: PageQuad): IntArray {
    val span = 1f - 2f * DOCUMENT_INSET
    val step = span / PAGE_GRID_SIDE
    val (topLeft, topRight, bottomRight, bottomLeft) = outline
    return IntArray(PAGE_GRID_SIDE * PAGE_GRID_SIDE) { index ->
        val u = DOCUMENT_INSET + (index % PAGE_GRID_SIDE + .5f) * step
        val v = DOCUMENT_INSET + (index / PAGE_GRID_SIDE + .5f) * step
        val x = mix(mix(topLeft.x, topRight.x, u), mix(bottomLeft.x, bottomRight.x, u), v) * (width - 1)
        val y = mix(mix(topLeft.y, topRight.y, u), mix(bottomLeft.y, bottomRight.y, u), v) * (height - 1)
        val left = x.toInt()
        val top = y.toInt()
        val right = minOf(left + 1, width - 1)
        val bottom = minOf(top + 1, height - 1)
        val upper = mix(light[top * width + left].toFloat(), light[top * width + right].toFloat(), x - left)
        val lower = mix(light[bottom * width + left].toFloat(), light[bottom * width + right].toFloat(), x - left)
        mix(upper, lower, y - top).roundToInt()
    }
}

private fun pageContrast(pageLight: IntArray): IntArray {
    val samples = IntArray(SAMPLES_PER_SIDE * SAMPLES_PER_SIDE)
    return IntArray(CONTENT_PATCHES * CONTENT_PATCHES) { patch ->
        val startX = (patch % CONTENT_PATCHES) * SAMPLES_PER_SIDE
        val startY = (patch / CONTENT_PATCHES) * SAMPLES_PER_SIDE
        for (index in samples.indices) {
            val x = startX + index % SAMPLES_PER_SIDE
            val y = startY + index / SAMPLES_PER_SIDE
            samples[index] = pageLight[y * PAGE_GRID_SIDE + x]
        }
        // Ignore the extremes of each patch so a shadow or small movement does not dominate it.
        samples.sort()
        samples[samples.lastIndex - 2] - samples[2]
    }
}

private fun medianExposureDifference(reference: IntArray, current: IntArray): Int {
    val counts = IntArray(511)
    for (index in reference.indices) counts[current[index] - reference[index] + 255]++
    var seen = 0
    for (index in counts.indices) {
        seen += counts[index]
        if (seen > reference.size / 2) return index - 255
    }
    return 0
}

private fun hasUnmatchedContent(reference: IntArray, current: IntArray, exposureOffset: Int): Boolean {
    var unmatched = 0
    var strongDifference = 0
    for (index in reference.indices) {
        val expected = reference[index] + exposureOffset
        var difference = abs(expected - current[index])
        if (difference <= MATCH_TOLERANCE) continue
        val x = index % PAGE_GRID_SIDE
        val y = index / PAGE_GRID_SIDE
        val left = (x - MATCH_RADIUS).coerceAtLeast(0)
        val right = (x + MATCH_RADIUS).coerceAtMost(PAGE_GRID_SIDE - 1)
        val top = (y - MATCH_RADIUS).coerceAtLeast(0)
        val bottom = (y + MATCH_RADIUS).coerceAtMost(PAGE_GRID_SIDE - 1)
        // A slightly different outline can shift strokes by a few normalized samples.
        search@ for (row in top..bottom) {
            for (column in left..right) {
                difference = minOf(difference, abs(expected - current[row * PAGE_GRID_SIDE + column]))
                if (difference <= MATCH_TOLERANCE) break@search
            }
        }
        if (difference <= MATCH_TOLERANCE) continue
        unmatched++
        strongDifference += (difference - 55).coerceAtLeast(0)
        if (unmatched >= 18 || strongDifference >= 110) return true
    }
    return false
}

private const val INK_WINDOW_RADIUS = 3
private const val LAYOUT_MARGIN = MATCH_RADIUS + INK_WINDOW_RADIUS
private const val INK_WINDOW_SIDE = 2 * INK_WINDOW_RADIUS + 1
private const val INK_WINDOW_AREA = INK_WINDOW_SIDE * INK_WINDOW_SIDE
private const val INK_NOISE_FLOOR = 4

private const val UNEVEN_LIGHT_THRESHOLD = 34
private const val SHADOW_LAYOUT_DIFFERENCE_PERCENT = 35

private fun haveDifferentStrokes(before: IntArray, after: IntArray): Boolean {
    val offset = medianExposureDifference(before, after)
    return hasUnmatchedContent(before, after, offset) || hasUnmatchedContent(after, before, -offset)
}

private fun samePageUnderShadow(before: IntArray, after: IntArray): Boolean {
    val reference = PaperLighting.estimate(before, PAGE_GRID_SIDE, PAGE_GRID_SIDE)
    val current = PaperLighting.estimate(after, PAGE_GRID_SIDE, PAGE_GRID_SIDE)
    if (reference.illuminationSpread(current) < UNEVEN_LIGHT_THRESHOLD) return false
    if (!hasMatchingLayout(before, after, SHADOW_LAYOUT_DIFFERENCE_PERCENT)) return false
    return !haveDifferentStrokes(equalizePaper(before, reference), equalizePaper(after, current))
}

private fun equalizePaper(light: IntArray, lighting: PaperLighting): IntArray {
    val raster = lighting.scale(PAGE_GRID_SIDE, PAGE_GRID_SIDE)
    val equalized = IntArray(light.size)
    for (y in 0 until PAGE_GRID_SIDE) {
        val row = raster.row(y)
        for (x in 0 until PAGE_GRID_SIDE) {
            val index = y * PAGE_GRID_SIDE + x
            val gain = (244f / row[x].coerceAtLeast(1f)).coerceIn(.7f, 1.65f)
            equalized[index] = (light[index] * gain).roundToInt().coerceIn(0, 255)
        }
    }
    return equalized
}

private fun hasMatchingLayout(
    before: IntArray,
    after: IntArray,
    maximumDifference: Int = MAX_LAYOUT_DIFFERENCE_PERCENT,
): Boolean {
    val reference = localInk(before)
    val current = localInk(after)
    val interior = LAYOUT_MARGIN until PAGE_GRID_SIDE - LAYOUT_MARGIN
    // Match one page-wide offset. Letting individual strokes shift freely can confuse two printed pages.
    for (dy in -MATCH_RADIUS..MATCH_RADIUS) {
        for (dx in -MATCH_RADIUS..MATCH_RADIUS) {
            var difference = 0
            var totalInk = 0
            for (y in interior) {
                val first = y * PAGE_GRID_SIDE
                val second = (y + dy) * PAGE_GRID_SIDE + dx
                for (x in interior) {
                    val original = reference[first + x]
                    val shifted = current[second + x]
                    difference += abs(original - shifted)
                    totalInk += original + shifted
                }
            }
            if (difference * 100L <= totalInk.toLong() * maximumDifference) return true
        }
    }
    return false
}

private fun localInk(light: IntArray): IntArray {
    val stride = PAGE_GRID_SIDE + 1
    val sums = IntArray(stride * stride)
    for (y in 0 until PAGE_GRID_SIDE) {
        var rowTotal = 0
        for (x in 0 until PAGE_GRID_SIDE) {
            rowTotal += light[y * PAGE_GRID_SIDE + x]
            sums[(y + 1) * stride + x + 1] = sums[y * stride + x + 1] + rowTotal
        }
    }
    val ink = IntArray(light.size)
    val interior = INK_WINDOW_RADIUS until PAGE_GRID_SIDE - INK_WINDOW_RADIUS
    for (y in interior) {
        val top = (y - INK_WINDOW_RADIUS) * stride
        val bottom = (y + INK_WINDOW_RADIUS + 1) * stride
        for (x in interior) {
            val left = x - INK_WINDOW_RADIUS
            val right = x + INK_WINDOW_RADIUS + 1
            val localTotal = sums[bottom + right] - sums[top + right] - sums[bottom + left] + sums[top + left]
            val index = y * PAGE_GRID_SIDE + x
            // Use contrast against the nearby paper to make the match independent of exposure.
            ink[index] = (localTotal - (light[index] + INK_NOISE_FLOOR) * INK_WINDOW_AREA).coerceAtLeast(0)
        }
    }
    return ink
}

private fun mix(start: Float, end: Float, fraction: Float) = start + (end - start) * fraction

internal class AutoCaptureGate {
    private var last: CaptureSample? = null
    private var captured: CaptureSample? = null
    private var stableReference: CaptureSample? = null
    private var stable = 0
    private var missing = 0
    private var stalled = 0

    // Samples are immutable once published. Only the six small history fields need
    // isolation while a background comparison can be cancelled by a manual shot.
    fun snapshot() = AutoCaptureGate().also { it.accept(this) }

    fun accept(next: AutoCaptureGate) {
        last = next.last
        captured = next.captured
        stableReference = next.stableReference
        stable = next.stable
        missing = next.missing
        stalled = next.stalled
    }

    // A slow copy or analysis can take longer than the sampling period on legacy devices.
    // Count actual gaps in preview delivery, not time spent processing fresh frames.
    fun missedFrame() {
        if (++stalled >= 3) retry()
    }

    fun ready(sample: CaptureSample): Boolean {
        stalled = 0
        if (sample.outline == null) {
            resetStability()
            if (++missing >= 3) captured = null
            return false
        }
        missing = 0
        // Compare with the start of the stable run so small movements cannot accumulate.
        if (stableReference?.let(sample::isStableSince) != true) {
            stableReference = sample
            stable = 0
        }
        stable++
        val previous = last
        last = sample

        if (stable < 3) return false
        val previousCapture = captured ?: return true
        // A single frame can make a thin stroke appear different as the viewfinder shifts.
        return !previousCapture.samePage(sample) && previous?.let { !previousCapture.samePage(it) } == true
    }

    fun noteCapture() {
        captured = last
        resetStability()
    }

    // A resumed stream must supply three fresh frames. Keep the last accepted sheet.
    fun retry() {
        stalled = 0
        missing = 0
        resetStability()
    }

    private fun resetStability() {
        last = null
        stableReference = null
        stable = 0
    }
}
