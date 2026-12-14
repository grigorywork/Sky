package com.mss9ln.sky

import kotlin.math.abs
import kotlin.math.roundToInt

private const val CONTENT_PATCHES = 12
private const val SAMPLES_PER_SIDE = 4
private const val DOCUMENT_INSET = .035f

internal data class CaptureSample(val outline: PageQuad?, val tones: IntArray, private val contrast: IntArray) {
    fun isStableSince(previous: CaptureSample): Boolean {
        val own = outline ?: return false
        val other = previous.outline ?: return false
        return own.near(other) && tones.indices.sumOf { abs(tones[it] - previous.tones[it]) } < 7 * tones.size
    }

    fun samePage(other: CaptureSample): Boolean {
        if (outline == null || other.outline == null) return false
        var changed = 0
        for (index in contrast.indices) {
            val difference = abs(contrast[index] - other.contrast[index])
            if (difference >= 80) return false
            if (difference > 30) changed++
            if (changed >= 3) return false
        }
        return true
    }

    companion object {
        fun from(light: IntArray, width: Int, height: Int): CaptureSample {
            val outline = DocumentEdges.find(light, width, height)
            val tones = IntArray(64) { index ->
                val x = ((2 * (index % 8) + 1) * width / 16).coerceAtMost(width - 1)
                val y = ((2 * (index / 8) + 1) * height / 16).coerceAtMost(height - 1)
                light[y * width + x]
            }
            val contrast = if (outline == null) IntArray(0) else pageContrast(light, width, height, outline)
            return CaptureSample(outline, tones, contrast)
        }
    }
}

private fun pageContrast(light: IntArray, width: Int, height: Int, outline: PageQuad): IntArray {
    val samples = IntArray(SAMPLES_PER_SIDE * SAMPLES_PER_SIDE)
    val span = 1f - 2f * DOCUMENT_INSET
    val step = span / (CONTENT_PATCHES * SAMPLES_PER_SIDE)
    val (topLeft, topRight, bottomRight, bottomLeft) = outline
    return IntArray(CONTENT_PATCHES * CONTENT_PATCHES) { patch ->
        val startX = (patch % CONTENT_PATCHES) * SAMPLES_PER_SIDE
        val startY = (patch / CONTENT_PATCHES) * SAMPLES_PER_SIDE
        for (index in samples.indices) {
            val u = DOCUMENT_INSET + (startX + index % SAMPLES_PER_SIDE + .5f) * step
            val v = DOCUMENT_INSET + (startY + index / SAMPLES_PER_SIDE + .5f) * step
            val x = mix(mix(topLeft.x, topRight.x, u), mix(bottomLeft.x, bottomRight.x, u), v) * (width - 1)
            val y = mix(mix(topLeft.y, topRight.y, u), mix(bottomLeft.y, bottomRight.y, u), v) * (height - 1)
            val left = x.toInt()
            val top = y.toInt()
            val right = minOf(left + 1, width - 1)
            val bottom = minOf(top + 1, height - 1)
            val upper = mix(light[top * width + left].toFloat(), light[top * width + right].toFloat(), x - left)
            val lower = mix(light[bottom * width + left].toFloat(), light[bottom * width + right].toFloat(), x - left)
            samples[index] = mix(upper, lower, y - top).roundToInt()
        }
        // Ignore the extremes of each patch so a shadow or small movement does not dominate it.
        samples.sort()
        samples[samples.lastIndex - 2] - samples[2]
    }
}

private fun mix(start: Float, end: Float, fraction: Float) = start + (end - start) * fraction

internal class AutoCaptureGate {
    private var last: CaptureSample? = null
    private var captured: CaptureSample? = null
    private var stable = 0
    private var missing = 0

    fun ready(sample: CaptureSample): Boolean {
        if (sample.outline == null) {
            last = null
            stable = 0
            if (++missing >= 3) captured = null
            return false
        }
        missing = 0
        stable = if (last?.let(sample::isStableSince) == true) stable + 1 else 1
        last = sample
        return stable >= 3 && captured?.samePage(sample) != true
    }

    fun noteCapture() {
        captured = last
        stable = 0
    }

    fun retry() {
        last = null
        stable = 0
    }
}
