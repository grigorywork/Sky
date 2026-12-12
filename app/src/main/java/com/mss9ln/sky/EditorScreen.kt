package com.mss9ln.sky

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
private val PreviewDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun pageBitmap(file: File, page: Page, edge: Int): State<Result<Bitmap>?> =
    produceState<Result<Bitmap>?>(null, file, page.pdfIndex, page.turns, page.crop, page.region, edge) {
        value = null
        value = withContext(PreviewDispatcher) {
            try {
                Result.success(PageImages.render(file, page, edge))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
    }

@Composable
internal fun EditorScreen(
    model: SkyViewModel,
    onOpen: () -> Unit,
    onPdf: () -> Unit,
    onImages: (ExportFormat, Boolean) -> Unit,
    onShare: (ShareDestination) -> Unit,
    onCloud: (CloudService) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var destinations by remember { mutableStateOf(false) }
    var imageFormat by remember { mutableStateOf<ExportFormat?>(null) }
    var paperMenu by remember { mutableStateOf(false) }
    val page = model.current
    val enabled = !model.busy && model.pendingExport == null

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val compact = maxHeight < 460.dp
        Column(
            (if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier.fillMaxSize())
                .fillMaxWidth().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkyAction(Icons.AutoMirrored.Filled.ArrowBack, "К съёмке") { model.show(SkyScreen.CAMERA) }
                Text("Страницы", style = MaterialTheme.typography.titleLarge)
                SkyAction(Icons.Filled.Add, "Добавить страницу", enabled, model::showAddPage)
            }
            if (page == null) {
                Box(
                    (if (compact) Modifier.height(180.dp) else Modifier.weight(1f)).fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    FilledTonalButton(onClick = onOpen, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Открыть файл")
                    }
                }
            } else {
                Box(
                    (if (compact) Modifier.height(164.dp) else Modifier.weight(1f)).fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    PreviewImage(model.source(page), page, 960, Modifier.fillMaxSize().padding(8.dp))
                    if (page.pdfIndex != null && !page.preservesPdf) {
                        Text(
                            "PDF → изображение",
                            Modifier.align(Alignment.BottomCenter).clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surface).padding(5.dp),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
                    SkyAction(Icons.Filled.Refresh, "Повернуть", enabled, model::rotate)
                    SkyAction(Icons.Filled.Edit, "Обрезать", enabled) { model.show(SkyScreen.CROP) }
                    SkyAction(Icons.Filled.Delete, "Удалить страницу", enabled, model::remove)
                }
                Filters(page.filter, enabled, model::filter)
                PageStrip(model, enabled)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(onClick = onPdf, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Сохранить PDF")
                    }
                    Box {
                        SkyAction(Icons.Filled.MoreVert, "Ещё", enabled) { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            fun item(action: () -> Unit) {
                                menu = false
                                action()
                            }
                            DropdownMenuItem(text = { Text("Поделиться") }, onClick = { item { destinations = true } })
                            CloudService.entries.forEach { service ->
                                DropdownMenuItem(text = { Text(service.title) }, onClick = { item { onCloud(service) } })
                            }
                            DropdownMenuItem(text = { Text("Формат страницы") }, onClick = { item { paperMenu = true } })
                            DropdownMenuItem(text = { Text("PNG") }, onClick = { item { imageFormat = ExportFormat.PNG } })
                            DropdownMenuItem(text = { Text("JPEG") }, onClick = { item { imageFormat = ExportFormat.JPEG } })
                            DropdownMenuItem(text = { Text("Переснять") }, onClick = { item(model::showReplacement) })
                            DropdownMenuItem(text = { Text("Открыть файл") }, onClick = { item(onOpen) })
                        }
                    }
                }
            }
        }
    }

    if (paperMenu && page != null) {
        AlertDialog(
            onDismissRequest = { paperMenu = false },
            title = { Text("Формат страницы") },
            text = {
                val default = if (page.pdfIndex == null) "По умолчанию · " + model.preferences.paperSize.name else "Из файла"
                Column(Modifier.heightIn(max = 336.dp).verticalScroll(rememberScrollState())) {
                    (listOf(null) + PaperSize.entries).forEach { size ->
                        DropdownMenuItem(
                            text = { Text(size?.name ?: default) },
                            trailingIcon = { if (size == page.paperSize) Icon(Icons.Filled.Check, "Выбран") },
                            onClick = {
                                paperMenu = false
                                model.paperSize(size)
                            },
                        )
                    }
                }
            },
            confirmButton = {},
        )
    }

    if (destinations) {
        AlertDialog(
            onDismissRequest = { destinations = false },
            title = { Text("Поделиться PDF") },
            text = {
                Column {
                    ShareDestination.entries.forEach { target ->
                        TextButton(
                            onClick = { destinations = false; onShare(target) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        ) { Text(target.label) }
                    }
                }
            },
            confirmButton = {},
        )
    }

    imageFormat?.let { format ->
        AlertDialog(
            onDismissRequest = { imageFormat = null },
            title = { Text(format.label) },
            confirmButton = {
                TextButton(onClick = { imageFormat = null; onImages(format, false) }) {
                    Text("Эта страница")
                }
            },
            dismissButton = {
                TextButton(onClick = { imageFormat = null; onImages(format, true) }) { Text("Все страницы") }
            },
        )
    }
}

@Composable
private fun Filters(current: PageFilter, enabled: Boolean, onFilter: (PageFilter) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp)) {
        PageFilter.entries.forEach { filter ->
            val active = current == filter
            val background by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                tween(140),
                label = "Filter selection",
            )
            Box(
                Modifier.weight(if (filter == PageFilter.ORIGINAL) 1.24f else 1f).heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(background)
                    .clickable(enabled = enabled, role = Role.Button) { onFilter(filter) }
                    .semantics { selected = active },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    filter.label, style = MaterialTheme.typography.labelMedium,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun PageStrip(model: SkyViewModel, enabled: Boolean) {
    val index = model.pages.indexOfFirst { it.id == model.selection }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SkyAction(Icons.AutoMirrored.Filled.ArrowBack, "Переместить влево", enabled && index > 0) {
            model.current?.let { model.move(it.id, -1) }
        }
        LazyRow(Modifier.weight(1f).padding(horizontal = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            itemsIndexed(model.pages, key = { _, page -> page.id }) { position, page ->
                val selected = model.selection == page.id
                val move by rememberUpdatedState<(Int) -> Unit>({ model.move(page.id, it) })
                var offset by remember(page.id) { mutableFloatStateOf(0f) }
                Box(
                    Modifier.animateItem(fadeInSpec = tween(130), placementSpec = tween(170), fadeOutSpec = tween(100))
                        .size(58.dp, 68.dp).zIndex(if (offset == 0f) 0f else 1f)
                        .graphicsLayer { translationX = offset }.clip(RoundedCornerShape(12.dp))
                        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant)
                        .semantics { contentDescription = "Страница " + (position + 1); this.selected = selected }
                        .clickable { model.select(page.id) }
                        .pointerInput(page.id, enabled) {
                            if (enabled) {
                                val step = 63.dp.toPx()
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { model.select(page.id) },
                                    onDragEnd = { move((offset / step).roundToInt()); offset = 0f },
                                    onDragCancel = { offset = 0f },
                                ) { change, distance ->
                                    change.consume()
                                    offset += distance.x
                                }
                            }
                        },
                ) {
                    PreviewImage(model.source(page), page, 160, Modifier.fillMaxSize().padding(5.dp))
                    Text(
                        (position + 1).toString(),
                        Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surface).padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }
        SkyAction(Icons.AutoMirrored.Filled.ArrowForward, "Переместить вправо", enabled && index in 0 until model.pages.lastIndex) {
            model.current?.let { model.move(it.id, 1) }
        }
    }
}

@Composable
private fun PreviewImage(file: File, page: Page, edge: Int, modifier: Modifier) {
    val result by pageBitmap(file, page, edge)
    val bitmap = result?.getOrNull()
    val mono by key(bitmap, page.filter) {
        produceState<Bitmap?>(null) {
            if (bitmap == null || page.filter != PageFilter.MONO) return@produceState
            value = withContext(PreviewDispatcher) {
                val context = currentCoroutineContext()
                try {
                    PageImages.monochrome(bitmap, whiteBackground = false, checkpoint = context::ensureActive)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
    val previewModifier = if (edge > 160) {
        val opacity by animateFloatAsState(if (bitmap != null) 1f else 0f, tween(140), label = "Page preview")
        modifier.graphicsLayer { alpha = opacity }
    } else modifier
    if (bitmap != null) {
        val color = remember(bitmap, mono, page.filter) {
            if (mono != null) null else PageImages.filterMatrix(bitmap, page.filter)?.let {
                ColorFilter.colorMatrix(ColorMatrix(it))
            }
        }
        Image(
            (mono ?: bitmap).asImageBitmap(), contentDescription = null, modifier = previewModifier,
            contentScale = ContentScale.Fit, colorFilter = color,
        )
    } else if (result?.isFailure == true && edge > 160) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("Страница не открылась") }
    }
}
