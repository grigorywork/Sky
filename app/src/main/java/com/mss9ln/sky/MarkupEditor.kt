package com.mss9ln.sky

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.hypot

@Composable
internal fun MarkupEditor(file: File, page: Page, onDismiss: () -> Unit, onDone: (List<PageMark>) -> Unit) {
    var marks by remember(page.id) { mutableStateOf(page.marks) }
    var draft by remember(page.id) { mutableStateOf<PageMark?>(null) }
    var tool by remember { mutableStateOf(MarkTool.LINE) }
    val bitmap by pageBitmap(file, page.copy(marks = emptyList()), 1100)
    val image = bitmap?.getOrNull()
    val crop = page.crop

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SkyAction(Icons.Filled.Close, "Отмена", onClick = onDismiss)
            Text("Пометки", style = MaterialTheme.typography.titleLarge)
        }
        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (image != null) {
                val aspect = image.width.toFloat() / image.height
                val visibleWidth = minOf(maxWidth, maxHeight * aspect)
                Box(Modifier.size(visibleWidth, visibleWidth / aspect)) {
                    Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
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
            } else if (bitmap?.isFailure == true) {
                Text("Страница не открылась")
            }
        }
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
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(onClick = { marks = marks.dropLast(1) }, enabled = marks.isNotEmpty()) { Text("Убрать") }
            Button(onClick = { onDone(marks) }, enabled = image != null, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Готово")
            }
        }
    }
}
