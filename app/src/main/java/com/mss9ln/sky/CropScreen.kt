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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun CropScreen(original: File, page: Page, onClose: () -> Unit, onDone: (Crop, PageQuad?) -> Unit) {
    var crop by remember(page.id) { mutableStateOf(page.crop) }
    var geometry by remember(page.id) { mutableStateOf(page.perspective) }
    var detecting by remember(page.id) { mutableStateOf(false) }
    var detectionFailed by remember(page.id) { mutableStateOf(false) }
    val preview by pageBitmap(original, page.copy(crop = Crop.Full, perspective = geometry), 1100)
    val bitmap = preview?.getOrNull()

    LaunchedEffect(detecting, page.id) {
        if (!detecting) return@LaunchedEffect
        val corners = withContext(Dispatchers.IO) { runCatching { PageImages.edges(original, page) }.getOrNull() }
        detectionFailed = corners == null
        if (corners != null) {
            geometry = corners
            crop = Crop.Full
        }
        detecting = false
    }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkyAction(Icons.Filled.Close, "Отмена", onClick = onClose)
            Text("Обрезка", style = MaterialTheme.typography.titleLarge)
        }
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (bitmap != null) {
                val aspect = bitmap.width.toFloat() / bitmap.height
                val imageWidth = minOf(maxWidth, maxHeight * aspect)
                Box(Modifier.size(imageWidth, imageWidth / aspect)) {
                    Image(bitmap.asImageBitmap(), contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    CropHandles(crop, { crop = it })
                }
            } else if (preview?.isFailure == true) {
                Text("Страница не открылась")
            }
        }
        if (detectionFailed) Text("Границы не найдены", style = MaterialTheme.typography.labelMedium)
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(
                onClick = {
                    crop = Crop.Full
                    geometry = null
                    detectionFailed = false
                },
                enabled = !detecting,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Сбросить")
            }
            TextButton(
                onClick = { detecting = true },
                enabled = !detecting && bitmap != null,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text("Авто") }
            Button(
                onClick = { onDone(crop, geometry) }, enabled = bitmap != null && !detecting,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("Готово")
            }
        }
    }
}

@Composable
private fun CropHandles(crop: Crop, update: (Crop) -> Unit) {
    val current = androidx.compose.runtime.rememberUpdatedState(crop)
    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
        var anchorLeft = false
        var anchorTop = false
        var rectangle = Crop.Full
        detectDragGestures(
            onDragStart = { point ->
                rectangle = current.value
                anchorLeft = point.x / size.width < (rectangle.left + rectangle.right) / 2f
                anchorTop = point.y / size.height < (rectangle.top + rectangle.bottom) / 2f
            },
        ) { change, delta ->
            change.consume()
            val minimum = 0.06f
            val dx = delta.x / size.width
            val dy = delta.y / size.height
            val x = if (anchorLeft) {
                rectangle.copy(left = (rectangle.left + dx).coerceIn(0f, rectangle.right - minimum))
            } else {
                rectangle.copy(right = (rectangle.right + dx).coerceIn(rectangle.left + minimum, 1f))
            }
            rectangle = if (anchorTop) {
                x.copy(top = (x.top + dy).coerceIn(0f, x.bottom - minimum))
            } else {
                x.copy(bottom = (x.bottom + dy).coerceIn(x.top + minimum, 1f))
            }
            update(rectangle)
        }
    }) {
        val left = crop.left * size.width
        val top = crop.top * size.height
        val right = crop.right * size.width
        val bottom = crop.bottom * size.height
        val shade = Color(0x68000000)
        drawRect(shade, size = Size(size.width, top))
        drawRect(shade, Offset(0f, bottom), Size(size.width, size.height - bottom))
        drawRect(shade, Offset(0f, top), Size(left, bottom - top))
        drawRect(shade, Offset(right, top), Size(size.width - right, bottom - top))
        val outline = Color(0xFF3B9CFF)
        drawRect(outline, Offset(left, top), Size(right - left, bottom - top), style = Stroke(2.dp.toPx()))
        for (x in listOf(left, right)) {
            for (y in listOf(top, bottom)) drawCircle(outline, 5.dp.toPx(), Offset(x, y))
        }
    }
}
