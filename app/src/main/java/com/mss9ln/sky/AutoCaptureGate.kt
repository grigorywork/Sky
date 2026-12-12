package com.mss9ln.sky

import kotlin.math.abs

internal data class CaptureSample(val outline: PageQuad?, val tones: IntArray) {
    fun matches(other: CaptureSample, tolerance: Int): Boolean {
        val own = outline ?: return false
        val candidate = other.outline ?: return false
        return own.near(candidate) && tones.indices.sumOf { abs(tones[it] - other.tones[it]) } < tolerance * tones.size
    }

    companion object {
        fun from(light: IntArray, width: Int, height: Int): CaptureSample {
            val tones = IntArray(64) { index ->
                val x = ((2 * (index % 8) + 1) * width / 16).coerceAtMost(width - 1)
                val y = ((2 * (index / 8) + 1) * height / 16).coerceAtMost(height - 1)
                light[y * width + x]
            }
            return CaptureSample(DocumentEdges.find(light, width, height), tones)
        }
    }
}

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
        stable = if (last?.matches(sample, tolerance = 7) == true) stable + 1 else 1
        last = sample
        return stable >= 3 && captured?.matches(sample, tolerance = 11) != true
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
