package com.mss9ln.sky

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun AdjustmentsDialog(file: File, page: Page, onDismiss: () -> Unit, onDone: (ToneAdjustments) -> Unit) {
    var brightness by remember(page.id) { mutableFloatStateOf(page.tones.brightness.toFloat()) }
    var contrast by remember(page.id) { mutableFloatStateOf(page.tones.contrast.toFloat()) }
    val tones = ToneAdjustments(brightness.roundToInt(), contrast.roundToInt())
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Яркость и контраст") },
        text = {
            Column {
                PreviewImage(file, page.copy(tones = tones), 420, Modifier.fillMaxWidth().height(126.dp))
                Text("Яркость")
                Slider(value = brightness, onValueChange = { brightness = it }, valueRange = -60f..60f)
                Text("Контраст")
                Slider(value = contrast, onValueChange = { contrast = it }, valueRange = -60f..60f)
            }
        },
        confirmButton = { TextButton(onClick = { onDone(tones) }) { Text("Готово") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun SpotEditor(file: File, page: Page, onDismiss: () -> Unit, onDone: (List<PageSpot>) -> Unit) {
    var spots by remember(page.id) { mutableStateOf(page.spots) }
    val bitmap by pageBitmap(file, page.copy(spots = emptyList(), marks = emptyList()), 1100)
    val image = bitmap?.getOrNull()
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            SkyAction(Icons.Filled.Close, "Отмена", onClick = onDismiss)
            Text("Очистка", style = MaterialTheme.typography.titleLarge)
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
            } else if (bitmap?.isFailure == true) {
                Text("Страница не открылась")
            }
        }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            TextButton(onClick = { spots = spots.dropLast(1) }, enabled = spots.isNotEmpty()) { Text("Убрать точку") }
            Button(onClick = { onDone(spots) }, enabled = image != null, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Готово")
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
internal fun PageNavigator(
    pages: List<Page>,
    active: Int,
    onDismiss: () -> Unit,
    onGo: (String) -> Unit,
    onRotate: (Set<String>) -> Unit,
    onRemove: (Set<String>) -> Unit,
) {
    var number by remember { mutableStateOf((active + 1).toString()) }
    var selecting by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmRemove by remember { mutableStateOf(false) }
    val target = number.toIntOrNull()?.let { pages.getOrNull(it - 1)?.id }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Удалить страницы?") },
            text = { Text("Выбрано ${chosen.size}") },
            confirmButton = { TextButton(onClick = { onRemove(chosen) }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Отмена") } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Страницы") },
        text = {
            if (selecting) {
                LazyColumn(Modifier.heightIn(max = 265.dp)) {
                    itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                        val checked = page.id in chosen
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Checkbox) {
                                chosen = if (checked) chosen - page.id else chosen + page.id
                            },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Checkbox(checked, onCheckedChange = null)
                            Text("Страница ${index + 1}")
                        }
                    }
                }
            } else {
                Column {
                    OutlinedTextField(
                        value = number,
                        onValueChange = { if (it.all(Char::isDigit)) number = it },
                        label = { Text("Номер страницы") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                    TextButton(onClick = { selecting = true }) { Text("Выбрать несколько") }
                }
            }
        },
        confirmButton = {
            if (selecting) {
                TextButton(onClick = { onRotate(chosen) }, enabled = chosen.isNotEmpty()) { Text("Повернуть") }
            } else {
                TextButton(onClick = { target?.let(onGo) }, enabled = target != null) { Text("Перейти") }
            }
        },
        dismissButton = {
            if (selecting) {
                TextButton(onClick = { confirmRemove = true }, enabled = chosen.isNotEmpty()) { Text("Удалить") }
            } else {
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
    )
}
