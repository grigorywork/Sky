package com.mss9ln.sky

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class CaptureSharpnessTest {
    @Test
    fun broadEdgesOnWritingWarnAboutBlur() {
        val width = 168
        val height = 192
        val sharp = IntArray(width * height) { offset ->
            val x = offset % width
            val y = offset / width
            if (x % 18 in 3..12 && y % 21 in 7..14) 38 else 234
        }
        val soft = IntArray(sharp.size) { offset ->
            val x = offset % width
            val y = offset / width
            var sum = 0
            for (row in y - 3..y + 3) {
                for (column in x - 3..x + 3) {
                    sum += sharp[row.coerceIn(0, height - 1) * width + column.coerceIn(0, width - 1)]
                }
            }
            sum / 49
        }
        val directional = IntArray(sharp.size) { offset ->
            val x = offset % width
            val row = offset / width * width
            (x - 3..x + 3).sumOf { column -> sharp[row + column.coerceIn(0, width - 1)] } / 7
        }
        assertFalse(hasSoftDocumentEdges(sharp, width, height))
        assertTrue(hasSoftDocumentEdges(directional, width, height))
        assertTrue(hasSoftDocumentEdges(soft, width, height))
    }

    @Test
    fun blankPaperAndASoftShadowDoNotWarn() {
        val width = 168
        val height = 192
        val shadow = IntArray(width * height) { 210 - it % width / 4 }
        val fold = IntArray(width * height) { index ->
            val x = index % width
            232 - (28 - abs(x - width / 2) * 2).coerceAtLeast(0) * 4
        }
        assertFalse(hasSoftDocumentEdges(shadow, width, height))
        assertFalse(hasSoftDocumentEdges(fold, width, height))
        assertFalse(hasSoftDocumentEdges(IntArray(9) { 170 }, 3, 3))
    }

    @Test
    fun faintPrintedStrokesWarnAfterStrongBlur() {
        val width = 168
        val height = 192
        val sharp = IntArray(width * height) { index ->
            val x = index % width
            val y = index / width
            if (x % 18 in 3..12 && y % 21 in 7..14) 168 else 234
        }
        fun blur(source: IntArray, horizontal: Boolean): IntArray = IntArray(source.size) { index ->
            val x = index % width
            val y = index / width
            val sum = (-4..4).sumOf { offset ->
                val column = if (horizontal) (x + offset).coerceIn(0, width - 1) else x
                val row = if (horizontal) y else (y + offset).coerceIn(0, height - 1)
                source[row * width + column]
            }
            (sum + 4) / 9
        }
        var soft = sharp
        repeat(2) { soft = blur(blur(soft, horizontal = true), horizontal = false) }
        assertFalse(hasSoftDocumentEdges(sharp, width, height))
        assertTrue(hasSoftDocumentEdges(soft, width, height))
    }
}
