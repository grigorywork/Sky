package com.mss9ln.sky

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.hypot
import kotlin.math.roundToInt

@Composable
private fun PageOverlayEditor(
    file: File,
    preview: Page,
    title: String,
    removeLabel: String,
    canRemove: Boolean,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
    tools: @Composable () -> Unit = {},
    overlay: @Composable (Bitmap) -> Unit,
) {
    val bitmap by pageBitmap(file, preview, 1100)
    val image = bitmap?.getOrNull()
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SkyAction(Icons.Filled.Close, "Отмена", onClick = onDismiss)
            Text(title, style = MaterialTheme.typography.titleLarge)
        }
        Box(
            Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                Box(Modifier.aspectRatio(image.width.toFloat() / image.height)) {
                    Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    overlay(image)
                }
            } else if (bitmap?.isFailure == true) {
                Text("Страница не открылась")
            }
        }
        tools()
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            SkyTextButton(onClick = onRemove, enabled = canRemove) { Text(removeLabel) }
            SkyButton(onClick = onDone, enabled = image != null, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Готово")
            }
        }
    }
}

@Composable
internal fun SpotEditor(file: File, page: Page, onDismiss: () -> Unit, onDone: (List<PageSpot>) -> Unit) {
    var spots by remember(page.id) { mutableStateOf(page.spots) }
    PageOverlayEditor(
        file = file,
        preview = page.copy(spots = emptyList(), marks = emptyList()),
        title = "Очистка",
        removeLabel = "Убрать точку",
        canRemove = spots.isNotEmpty(),
        onRemove = { spots = spots.dropLast(1) },
        onDismiss = onDismiss,
        onDone = { onDone(spots) },
    ) { image ->
        val crop = page.crop
        val cropW = crop.right - crop.left
        val cropH = crop.bottom - crop.top
        Canvas(Modifier.fillMaxSize().pointerInput(image, crop) {
            detectTapGestures { point ->
                val x = (point.x / size.width).coerceIn(0f, 1f)
                val y = (point.y / size.height).coerceIn(0f, 1f)
                val radius = minOf(image.width, image.height) * .023f
                val color = surroundingColor(image, x * image.width, y * image.height, radius)
                spots = spots + PageSpot(
                    crop.left + x * cropW, crop.top + y * cropH,
                    radius / image.width * cropW, radius / image.height * cropH, color,
                )
            }
        }) {
            for (spot in spots) {
                val radiusX = spot.rx / cropW * size.width
                val radiusY = spot.ry / cropH * size.height
                val x = (spot.x - crop.left) / cropW * size.width
                val y = (spot.y - crop.top) / cropH * size.height
                drawOval(Color(spot.color), Offset(x - radiusX, y - radiusY), Size(radiusX * 2f, radiusY * 2f))
            }
        }
    }
}

private fun surroundingColor(image: Bitmap, x: Float, y: Float, radius: Float): Int {
    val reach = radius * 1.65f
    val samples = listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1, -1 to -1, 1 to 1, -1 to 1, 1 to -1)
    return samples.map { (dx, dy) ->
        image.getPixel(
            (x + dx * reach).roundToInt().coerceIn(0, image.width - 1),
            (y + dy * reach).roundToInt().coerceIn(0, image.height - 1),
        )
    }.sortedBy { color ->
        android.graphics.Color.red(color) * 77 + android.graphics.Color.green(color) * 150 +
            android.graphics.Color.blue(color) * 29
    }[4]
}

@Composable
internal fun MarkupEditor(file: File, page: Page, onDismiss: () -> Unit, onDone: (List<PageMark>) -> Unit) {
    var marks by remember(page.id) { mutableStateOf(page.marks) }
    var draft by remember(page.id) { mutableStateOf<PageMark?>(null) }
    var tool by remember { mutableStateOf(MarkTool.LINE) }
    val crop = page.crop
    PageOverlayEditor(
        file = file,
        preview = page.copy(marks = emptyList()),
        title = "Пометки",
        removeLabel = "Убрать",
        canRemove = marks.isNotEmpty(),
        onRemove = { marks = marks.dropLast(1) },
        onDismiss = onDismiss,
        onDone = { onDone(marks) },
        tools = {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MarkTool.entries.forEach { option ->
                    FilterChip(
                        selected = tool == option,
                        onClick = { tool = option },
                        label = { Text(option.title) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    )
                }
            }
        },
    ) { image ->
        Canvas(Modifier.fillMaxSize().pointerInput(tool, crop, image) {
            fun corner(point: Offset): PageCorner {
                val x = (point.x / size.width).coerceIn(0f, 1f)
                val y = (point.y / size.height).coerceIn(0f, 1f)
                return PageCorner(crop.left + x * (crop.right - crop.left), crop.top + y * (crop.bottom - crop.top))
            }
            detectDragGestures(
                onDragStart = { point ->
                    val start = corner(point)
                    draft = PageMark(tool, start, start)
                },
                onDragEnd = {
                    draft?.let { mark ->
                        if (hypot(mark.end.x - mark.start.x, mark.end.y - mark.start.y) >= .008f) marks = marks + mark
                    }
                    draft = null
                },
                onDragCancel = { draft = null },
            ) { change, _ ->
                change.consume()
                draft = draft?.copy(end = corner(change.position))
            }
        }) {
            val all = draft?.let { marks + it } ?: marks
            drawIntoCanvas { canvas -> drawPageMarks(canvas.nativeCanvas, all, crop, size.width, size.height) }
        }
    }
}
