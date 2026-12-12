package com.mss9ln.sky

import android.graphics.Canvas
import android.graphics.Paint
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import kotlin.math.hypot

internal enum class MarkTool(val title: String) {
    LINE("Линия"), ARROW("Стрелка"), OVAL("Овал"),
}

internal data class PageMark(val tool: MarkTool, val start: PageCorner, val end: PageCorner) {
    fun rotate() = PageMark(tool, start.rotate(), end.rotate())

    fun geometry(point: (PageCorner) -> MarkPoint, unit: Float): MarkShape {
        val a = point(start)
        val b = point(end)
        if (tool == MarkTool.OVAL) return MarkShape.Oval(a, b)
        val bar = a to b
        val length = hypot(b.x - a.x, b.y - a.y)
        if (tool != MarkTool.ARROW || length < .01f) return MarkShape.Segments(listOf(bar))
        val dx = (b.x - a.x) / length
        val dy = (b.y - a.y) / length
        val head = minOf(length * .35f, unit * .06f)
        val left = MarkPoint(b.x - head * (dx - .52f * dy), b.y - head * (dy + .52f * dx))
        val right = MarkPoint(b.x - head * (dx + .52f * dy), b.y - head * (dy - .52f * dx))
        return MarkShape.Segments(listOf(bar, b to left, b to right))
    }
}

internal data class MarkPoint(val x: Float, val y: Float)

internal sealed interface MarkShape {
    data class Segments(val lines: List<Pair<MarkPoint, MarkPoint>>) : MarkShape
    data class Oval(val first: MarkPoint, val second: MarkPoint) : MarkShape
}

internal fun drawPageMarks(canvas: Canvas, marks: List<PageMark>, crop: Crop, width: Float, height: Float) {
    val unit = minOf(width, height)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MARK_COLOR
        strokeWidth = unit * .006f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        style = Paint.Style.STROKE
    }
    for (mark in marks) {
        val shape = mark.geometry({ point ->
            MarkPoint(
                (point.x - crop.left) * width / (crop.right - crop.left),
                (point.y - crop.top) * height / (crop.bottom - crop.top),
            )
        }, unit)
        when (shape) {
            is MarkShape.Segments -> shape.lines.forEach { (a, b) -> canvas.drawLine(a.x, a.y, b.x, b.y, paint) }
            is MarkShape.Oval -> canvas.drawOval(
                minOf(shape.first.x, shape.second.x), minOf(shape.first.y, shape.second.y),
                maxOf(shape.first.x, shape.second.x), maxOf(shape.first.y, shape.second.y), paint,
            )
        }
    }
}

internal fun writePageMarks(
    document: PDDocument,
    page: PDPage,
    marks: List<PageMark>,
    bounds: PaperBounds,
    x: Float,
    y: Float,
) {
    if (marks.isEmpty()) return
    val unit = minOf(bounds.width, bounds.height)
    PDPageContentStream(document, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
        stream.addRect(x, y, bounds.width, bounds.height)
        stream.clip()
        stream.setStrokingColor(PDColor(floatArrayOf(179f / 255f, 54f / 255f, 62f / 255f), PDDeviceRGB.INSTANCE))
        stream.setLineWidth(unit * .006f)
        stream.setLineCapStyle(1)
        stream.setLineJoinStyle(1)
        for (mark in marks) {
            val shape = mark.geometry({ point -> pdfMarkPoint(point, page.rotation, bounds, x, y) }, unit)
            when (shape) {
                is MarkShape.Segments -> shape.lines.forEach { (a, b) ->
                    stream.moveTo(a.x, a.y)
                    stream.lineTo(b.x, b.y)
                }
                is MarkShape.Oval -> stream.markOval(shape.first, shape.second)
            }
            stream.stroke()
        }
    }
}

internal fun pdfMarkPoint(point: PageCorner, rotation: Int, bounds: PaperBounds, x: Float, y: Float): MarkPoint {
    val (u, v) = when (rotation) {
        90 -> point.y to point.x
        180 -> (1f - point.x) to point.y
        270 -> (1f - point.y) to (1f - point.x)
        else -> point.x to (1f - point.y)
    }
    return MarkPoint(x + u * bounds.width, y + v * bounds.height)
}

private fun PDPageContentStream.markOval(a: MarkPoint, b: MarkPoint) {
    val x = (a.x + b.x) / 2f
    val y = (a.y + b.y) / 2f
    val rx = kotlin.math.abs(a.x - b.x) / 2f
    val ry = kotlin.math.abs(a.y - b.y) / 2f
    val dx = rx * .5522848f
    val dy = ry * .5522848f
    moveTo(x + rx, y)
    curveTo(x + rx, y + dy, x + dx, y + ry, x, y + ry)
    curveTo(x - dx, y + ry, x - rx, y + dy, x - rx, y)
    curveTo(x - rx, y - dy, x - dx, y - ry, x, y - ry)
    curveTo(x + dx, y - ry, x + rx, y - dy, x + rx, y)
    closePath()
}

private const val MARK_COLOR = -0x4cc9c2
