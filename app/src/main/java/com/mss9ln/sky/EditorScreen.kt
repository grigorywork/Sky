package com.mss9ln.sky

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalCoroutinesApi::class)
private val PreviewDispatcher = Dispatchers.IO.limitedParallelism(2)
private val ThumbnailWidth = 64.dp
private val ThumbnailHeight = 76.dp
private val ThumbnailSpacing = 5.dp

@Composable
internal fun pageBitmap(file: File, page: Page, edge: Int): State<Result<Bitmap>?> {
    val cache = LocalContext.current.cacheDir
    return key(file, page.pdfIndex, page.turns, page.crop, page.region, page.perspective, page.spots, page.bookCurve, page.marks) {
        produceState<Result<Bitmap>?>(null, edge, cache) {
            val render = withContext(PreviewDispatcher) {
                try {
                    val context = currentCoroutineContext()
                    Result.success(PageImages.render(
                        file, page, edge, pdfCache = cache, detailedPreview = true, checkpoint = context::ensureActive,
                    ))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Result.failure(error)
                }
            }
            if (render.isSuccess || value?.isSuccess != true) value = render
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorScreen(
    model: SkyViewModel,
    onOpen: () -> Unit,
    onAppend: () -> Unit,
    onPdf: () -> Unit,
    onImages: (ExportFormat, Boolean) -> Unit,
    onShare: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var imagesOpen by rememberSaveable { mutableStateOf(false) }
    var paperMenu by rememberSaveable { mutableStateOf(false) }
    var shareName by rememberSaveable { mutableStateOf<String?>(null) }
    var draftsOpen by rememberSaveable { mutableStateOf(false) }
    var tonesOpen by remember { mutableStateOf(false) }
    var navigatorOpen by remember { mutableStateOf(false) }
    val page = model.current
    val enabled = model.readyForImport
    val selectedIndex = model.pages.indexOfFirst { it.id == model.selection }

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val fontScale = LocalDensity.current.fontScale
        val condensed = maxWidth < 320.dp || fontScale > 1.35f
        val compact = maxHeight < 460.dp || (condensed && maxHeight < 600.dp) ||
            (model.editingToolsOpen && maxHeight < 560.dp)
        val multiplePages = model.pages.size > 1
        val actionSpacing = when {
            maxWidth < 288.dp -> 0.dp
            multiplePages && maxWidth < 334.dp -> 3.dp
            else -> 6.dp
        }
        val filterColumns = when {
            maxWidth < 236.dp && fontScale > 1.6f -> 1
            condensed -> 2
            multiplePages && maxWidth >= 320.dp * fontScale.coerceAtLeast(1f) -> 5
            else -> 4
        }
        Column(
            Modifier.fillMaxSize().padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkyAction(Icons.AutoMirrored.Filled.ArrowBack, "К съёмке") { model.show(SkyScreen.CAMERA) }
                SkyAction(painterResource(R.drawable.ic_drafts), "Черновики", model.canSwitchDraft) { draftsOpen = true }
                if (model.pages.size > 1) {
                    Text(
                        "${selectedIndex + 1} / ${model.pages.size}", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        "Страницы", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (page == null) {
                    Spacer(Modifier.size(48.dp))
                } else {
                    Box {
                        SkyAction(Icons.Filled.Add, "Добавить страницу", enabled) { addMenu = true }
                        DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                            DropdownMenuItem(text = { Text("Снять") }, onClick = {
                                addMenu = false
                                model.showAddPage()
                            })
                            DropdownMenuItem(text = { Text("Фото или PDF") }, onClick = {
                                addMenu = false
                                onAppend()
                            })
                        }
                    }
                }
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
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        .then(if (compact) Modifier.verticalScroll(rememberScrollState()) else Modifier),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Column((if (compact) Modifier else Modifier.weight(1f)).fillMaxWidth()) {
                        EditorPagePreview(
                            model.source(page), page,
                            (if (compact) Modifier.height(172.dp) else Modifier.weight(1f)).fillMaxWidth(),
                        )
                        if (page.pdfIndex != null && !page.preservesPdf) {
                            Text(
                                "PDF → изображение",
                                Modifier.align(Alignment.CenterHorizontally).padding(bottom = 4.dp).clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surface).padding(5.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    EditorTools(
                        model, page, enabled, filterColumns, actionSpacing,
                        onPaper = { paperMenu = true }, onTones = { tonesOpen = true },
                    )
                    PageStrip(model, enabled, selectedIndex)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pdfLabel = if (condensed) Modifier.semantics { contentDescription = "Сохранить PDF" } else Modifier
                    Button(
                        onClick = onPdf, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).then(pdfLabel),
                        contentPadding = PaddingValues(horizontal = if (condensed) 10.dp else 22.dp, vertical = 8.dp),
                    ) {
                        Icon(painterResource(R.drawable.ic_save_pdf), null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(if (condensed) "PDF" else "Сохранить PDF", maxLines = 1)
                    }
                    Box {
                        SkyAction(Icons.Filled.MoreVert, "Ещё", enabled) { menu = true }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Поделиться PDF") },
                                leadingIcon = { Icon(Icons.Filled.Share, null) },
                                onClick = {
                                    menu = false
                                    shareName = model.preferences.nextFileStem()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Экспорт изображений") },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_export_images), null) },
                                onClick = {
                                    menu = false
                                    imagesOpen = true
                                },
                            )
                            if (multiplePages) {
                                HorizontalDivider()
                                DropdownMenuItem(
                                    text = { Text("К странице") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.List, null) },
                                    onClick = {
                                        menu = false
                                        navigatorOpen = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Переместить влево") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) },
                                    enabled = selectedIndex > 0,
                                    onClick = {
                                        menu = false
                                        model.move(page.id, -1)
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text("Переместить вправо") },
                                    leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowForward, null) },
                                    enabled = selectedIndex in 0 until model.pages.lastIndex,
                                    onClick = {
                                        menu = false
                                        model.move(page.id, 1)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (draftsOpen && model.canSwitchDraft) {
        DraftPicker(
            drafts = model.drafts(), active = model.activeDraft, onDismiss = { draftsOpen = false },
            onOpen = { id ->
                draftsOpen = false
                model.switchDraft(id)
            },
            onNew = {
                draftsOpen = false
                model.newDraft()
            },
        )
    }

    if (paperMenu && page != null) {
        PaperSizeDialog(
            file = model.source(page),
            page = page,
            defaultSize = model.preferences.paperSize,
            onDismiss = { paperMenu = false },
            onDone = { size ->
                paperMenu = false
                model.paperSize(size)
            },
        )
    }

    if (tonesOpen && page != null) {
        AdjustmentsDialog(model.source(page), page, onDismiss = { tonesOpen = false }) { adjustment ->
            tonesOpen = false
            model.tones(adjustment)
        }
    }

    if (navigatorOpen) {
        PageNavigator(
            pages = model.pages,
            active = model.pages.indexOfFirst { it.id == model.selection },
            onDismiss = { navigatorOpen = false },
            onGo = { id ->
                navigatorOpen = false
                model.select(id)
            },
        )
    }

    if (imagesOpen) {
        ImageExportDialog(multiplePages = model.pages.size > 1, onDismiss = { imagesOpen = false }) { format, all ->
            imagesOpen = false
            onImages(format, all)
        }
    }
    shareName?.let { name ->
        val filename = pdfFileName(name)
        AlertDialog(
            onDismissRequest = { shareName = null },
            title = { Text("Имя PDF") },
            text = {
                OutlinedTextField(
                    value = name, onValueChange = { shareName = it },
                    singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text("Название") }, isError = name.isNotEmpty() && filename == null,
                )
            },
            confirmButton = {
                TextButton(enabled = filename != null, onClick = {
                    if (filename != null) {
                        shareName = null
                        onShare(filename)
                    }
                }) { Text("Поделиться") }
            },
            dismissButton = { TextButton(onClick = { shareName = null }) { Text("Отмена") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditorTools(
    model: SkyViewModel,
    page: Page,
    enabled: Boolean,
    filterColumns: Int,
    actionSpacing: Dp,
    onPaper: () -> Unit,
    onTones: () -> Unit,
) {
    val expanded = model.editingToolsOpen
    var picker by rememberSaveable(model.activeDraft) { mutableStateOf(false) }
    var chosen by rememberSaveable(model.activeDraft, stateSaver = PageSelectionSaver) {
        mutableStateOf(emptyList<String>())
    }
    var confirmRemove by rememberSaveable(model.activeDraft) { mutableStateOf(false) }
    val group = if (chosen.isEmpty()) emptySet() else chosen.toSet().intersect(model.pages.mapTo(mutableSetOf(), Page::id))
    val editingGroup = group.size > 1
    val arrow by animateFloatAsState(if (expanded) 180f else 0f, tween(230), label = "Editing tools arrow")
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FilledTonalButton(
            onClick = {
                if (expanded) chosen = emptyList()
                model.toggleEditingTools()
            },
            modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_page_adjust), null, Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Редактирование", maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp).graphicsLayer { rotationZ = arrow })
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(230, easing = FastOutSlowInEasing)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(200, easing = FastOutSlowInEasing)) + fadeOut(tween(160)),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (editingGroup) {
                    Text("Выбрано ${group.size}", Modifier.align(Alignment.CenterHorizontally))
                } else {
                    Filters(
                        current = page.filter,
                        enabled = enabled,
                        columns = filterColumns,
                        canApplyToAll = model.pages.any { it.filter != page.filter || it.tones != page.tones },
                        onApplyToAll = if (model.pages.size > 1) model::applyAppearanceToAll else null,
                        onFilter = model::filter,
                    )
                }
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(actionSpacing, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SkyAction(Icons.Filled.Refresh, "Повернуть", enabled) {
                        model.rotatePages(if (editingGroup) group else setOf(page.id))
                    }
                    if (!editingGroup) {
                        SkyAction(painterResource(R.drawable.ic_crop), "Обрезать", enabled) { model.show(SkyScreen.CROP) }
                        SkyAction(painterResource(R.drawable.ic_page_adjust), "Яркость и контраст", enabled, onClick = onTones)
                        SkyAction(painterResource(R.drawable.ic_retake), "Переснять", enabled, onClick = model::showReplacement)
                    }
                    SkyAction(
                        Icons.Filled.Delete, if (editingGroup) "Удалить страницы" else "Удалить страницу",
                        enabled, destructive = true,
                    ) {
                        if (editingGroup) confirmRemove = true else model.removePages(setOf(page.id))
                    }
                    if (model.pages.size > 1) {
                        if (editingGroup) {
                            SkyAction(Icons.Filled.Close, "Снять выбор", enabled) { chosen = emptyList() }
                        } else {
                            SkyAction(painterResource(R.drawable.ic_page_selection), "Выбрать страницы", enabled) { picker = true }
                        }
                    }
                }
                if (!editingGroup) FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    TextButton(
                        onClick = { model.show(SkyScreen.CLEANUP) }, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Очистить пятна" },
                    ) {
                        Icon(painterResource(R.drawable.ic_spot_cleanup), null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Пятна")
                    }
                    TextButton(
                        onClick = { model.show(SkyScreen.MARKUP) }, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Пометки")
                    }
                    TextButton(
                        onClick = model::copyPageText, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Скопировать текст страницы" },
                    ) {
                        Icon(painterResource(R.drawable.ic_copy_text), null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Текст")
                    }
                    TextButton(
                        onClick = onPaper, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Формат страницы" },
                    ) {
                        val format = page.paperSize?.name ?: if (page.pdfIndex == null) model.preferences.paperSize.name else "Из файла"
                        Text("Формат · $format")
                    }
                    if (page.region != Crop.Full) {
                        TextButton(onClick = model::toggleBookCurve, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (page.bookCurve == null) "Выпрямить" else "Сбросить выпрямление")
                        }
                    }
                }
            }
        }
    }

    if (picker && model.pages.size > 1) {
        PageSelectionDialog(model.pages, page.id, onDismiss = { picker = false }) { selected ->
            chosen = selected
            picker = false
        }
    }
    if (confirmRemove && editingGroup) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Удалить страницы?") },
            text = { Text("Выбрано ${group.size}") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRemove = false
                    chosen = emptyList()
                    model.removePages(group)
                }) { Text("Удалить") }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun ImageExportDialog(multiplePages: Boolean, onDismiss: () -> Unit, onSave: (ExportFormat, Boolean) -> Unit) {
    val formats = listOf(ExportFormat.PNG, ExportFormat.JPEG)
    var format by rememberSaveable { mutableStateOf(ExportFormat.PNG) }
    var all by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text("Экспорт изображений") },
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val singleColumn = maxWidth.value / LocalDensity.current.fontScale < 190f
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ExportChoices("Формат", formats.map(ExportFormat::label), formats.indexOf(format)) { format = formats[it] }
                    if (multiplePages) {
                        ExportChoices("Страницы", listOf("Эта страница", "Все страницы"), if (all) 1 else 0, singleColumn) {
                            all = it == 1
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(format, all && multiplePages) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отмена") }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExportChoices(
    title: String,
    choices: List<String>,
    active: Int,
    singleColumn: Boolean = false,
    onChoose: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        FlowRow(
            Modifier.fillMaxWidth().selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = if (singleColumn) 1 else 2,
        ) {
            choices.forEachIndexed { index, label ->
                val activeChoice = index == active
                Surface(
                    selected = activeChoice,
                    onClick = { onChoose(index) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics { role = Role.RadioButton },
                    shape = MaterialTheme.shapes.medium,
                    color = if (activeChoice) colors.primaryContainer else colors.surfaceVariant,
                    contentColor = if (activeChoice) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    border = if (activeChoice) BorderStroke(1.dp, colors.primary) else null,
                ) {
                    Box(Modifier.padding(horizontal = 8.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                        Text(label, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Filters(
    current: PageFilter,
    enabled: Boolean,
    columns: Int,
    canApplyToAll: Boolean,
    onApplyToAll: (() -> Unit)?,
    onFilter: (PageFilter) -> Unit,
) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        maxItemsInEachRow = columns,
    ) {
        PageFilter.entries.forEach { filter ->
            val active = current == filter
            val weight = if (columns == 5) {
                when (filter) {
                    PageFilter.ORIGINAL -> 1.30f
                    PageFilter.AUTO -> .84f
                    PageFilter.GRAY -> .98f
                    PageFilter.MONO -> .75f
                }
            } else if (columns == 4 && filter == PageFilter.ORIGINAL) 1.24f else 1f
            val background by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                tween(140),
                label = "Filter selection",
            )
            Box(
                Modifier.weight(weight).heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(background)
                    .clickable(enabled = enabled, role = Role.Button) { onFilter(filter) }
                    .semantics { selected = active },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    filter.label, style = MaterialTheme.typography.labelMedium,
                    color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = if (active) FontWeight.SemiBold else null,
                    maxLines = 1,
                )
            }
        }
        if (onApplyToAll != null) {
            val width = if (columns == 5) Modifier.weight(1.53f) else Modifier
            FilledTonalButton(
                onClick = onApplyToAll,
                enabled = enabled && canApplyToAll,
                modifier = width.heightIn(min = 48.dp).semantics { contentDescription = "Применить ко всем страницам" },
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Icon(painterResource(R.drawable.ic_apply_all), null, Modifier.size(16.dp))
                Spacer(Modifier.size(4.dp))
                Text("На все", maxLines = 1)
            }
        }
    }
}

@Composable
private fun PageStrip(model: SkyViewModel, enabled: Boolean, index: Int) {
    val strip = rememberLazyListState()
    val thumbnailEdge = with(LocalDensity.current) { (ThumbnailHeight - 6.dp).toPx() * 1.2f }
        .roundToInt().coerceIn(160, 400)
    LaunchedEffect(index) {
        if (index >= 0 && strip.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            strip.animateScrollToItem(index)
        }
    }
    LazyRow(
        Modifier.fillMaxWidth(),
        state = strip,
        horizontalArrangement = Arrangement.spacedBy(ThumbnailSpacing),
    ) {
        itemsIndexed(model.pages, key = { _, page -> page.id }) { position, page ->
            val selected = model.selection == page.id
            val move by rememberUpdatedState<(Int) -> Unit>({ model.move(page.id, it) })
            val currentPosition by rememberUpdatedState(position)
            val lastIndex by rememberUpdatedState(model.pages.lastIndex)
            val scope = rememberCoroutineScope()
            var offset by remember(page.id) { mutableFloatStateOf(0f) }
            var settling by remember(page.id) { mutableStateOf(false) }
            var settleJob by remember(page.id) { mutableStateOf<Job?>(null) }
            fun settle() {
                settleJob?.cancel()
                settleJob = scope.launch {
                    animate(offset, 0f, animationSpec = tween(220, easing = FastOutSlowInEasing)) { value, _ -> offset = value }
                    settling = false
                }
            }
            val frame = RoundedCornerShape(10.dp)
            val outline by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                tween(200, easing = FastOutSlowInEasing), label = "Selected page",
            )
            Box(
                Modifier.animateItem(
                    fadeInSpec = tween(180),
                    placementSpec = if (settling) null else tween(200, easing = FastOutSlowInEasing),
                    fadeOutSpec = tween(140),
                )
                    .size(ThumbnailWidth, ThumbnailHeight).zIndex(if (offset == 0f) 0f else 1f)
                    .graphicsLayer { translationX = offset }.clip(frame)
                    .background(MaterialTheme.colorScheme.surfaceVariant).border(1.5.dp, outline, frame)
                    .semantics { contentDescription = "Страница " + (position + 1); this.selected = selected }
                    .clickable { model.select(page.id) }
                    .pointerInput(page.id, enabled) {
                        if (enabled) {
                            val step = (ThumbnailWidth + ThumbnailSpacing).toPx()
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    settleJob?.cancel()
                                    settling = false
                                    model.select(page.id)
                                },
                                onDragEnd = {
                                    val draggedPages = (offset / step).roundToInt()
                                    val movement = draggedPages.coerceIn(-currentPosition, (lastIndex - currentPosition).coerceAtLeast(0))
                                    settling = true
                                    offset -= movement * step
                                    move(movement)
                                    settle()
                                },
                                onDragCancel = { settle() },
                            ) { change, distance ->
                                change.consume()
                                offset += distance.x
                            }
                        }
                    },
            ) {
                PreviewImage(model.source(page), page, thumbnailEdge, Modifier.fillMaxSize().padding(3.dp))
                Text(
                    (position + 1).toString(),
                    Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

@Composable
internal fun PreviewImage(
    file: File,
    page: Page,
    edge: Int,
    modifier: Modifier,
    original: Boolean = false,
    beforeCleanup: Bitmap? = null,
    onImageSize: ((IntSize) -> Unit)? = null,
) {
    val result by pageBitmap(file, if (page.marks.isEmpty()) page else page.copy(marks = emptyList()), edge)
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
    val previewModifier = if (edge >= 480) {
        val opacity by animateFloatAsState(
            if (bitmap != null) 1f else 0f, tween(180, easing = FastOutSlowInEasing), label = "Page preview",
        )
        modifier.graphicsLayer { alpha = opacity }
    } else modifier
    if (bitmap != null) {
        if (onImageSize != null) SideEffect { onImageSize(IntSize(bitmap.width, bitmap.height)) }
        val color = remember(bitmap, mono, page.filter, page.tones) {
            PageImages.filterMatrix(bitmap, if (mono != null) PageFilter.ORIGINAL else page.filter, page.tones)?.let {
                ColorFilter.colorMatrix(ColorMatrix(it))
            }
        }
        val contentModifier = if (original || page.marks.isEmpty()) previewModifier else previewModifier.drawWithContent {
            drawContent()
            val scale = minOf(size.width / bitmap.width, size.height / bitmap.height)
            val width = bitmap.width * scale
            val height = bitmap.height * scale
            drawIntoCanvas { surface ->
                val canvas = surface.nativeCanvas
                val state = canvas.save()
                try {
                    canvas.translate((size.width - width) / 2f, (size.height - height) / 2f)
                    canvas.clipRect(0f, 0f, width, height)
                    drawPageMarks(canvas, page.marks, page.crop, width, height)
                } finally {
                    canvas.restoreToCount(state)
                }
            }
        }
        val displayed = if (original) beforeCleanup ?: bitmap else mono ?: bitmap
        Image(
            displayed.asImageBitmap(), contentDescription = null, modifier = contentModifier,
            contentScale = ContentScale.Fit, colorFilter = if (original) null else color,
        )
    } else if (result?.isFailure == true && edge >= 480) {
        Box(modifier, contentAlignment = Alignment.Center) { Text("Страница не открылась") }
    }
}
