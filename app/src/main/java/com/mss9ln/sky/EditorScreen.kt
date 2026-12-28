package com.mss9ln.sky

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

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
    var navigatorOpen by remember { mutableStateOf(false) }
    val pages = model.pages
    val selection = model.selection
    val selectedIndex = remember(pages, selection) { pages.indexOfFirst { it.id == selection } }
    val page = pages.getOrNull(selectedIndex)
    val enabled = model.readyForImport

    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val density = LocalDensity.current
        val fontScale = density.fontScale
        val editorEdge = maxOf(maxWidth, maxHeight)
        val previewEdge = with(density) { editorEdge.roundToPx() }
        val condensed = maxWidth < 320.dp || fontScale > 1.35f
        // Let expanded tools scroll on narrow screens and with large text, keeping room for the preview.
        val compact = condensed || maxHeight < 560.dp
        // Reserve room for the tool toggle, page strip and fixed top and bottom bars.
        val compactPreviewHeight = (maxHeight - 176.dp - EditorPageStripHeight).coerceAtLeast(112.dp)
        val multiplePages = pages.size > 1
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
                if (multiplePages) {
                    Text(
                        "${selectedIndex + 1} / ${pages.size}", Modifier.weight(1f),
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
                        SkyMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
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
                    SkyTonalButton(onClick = onOpen, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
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
                        key(model.activeDraft) {
                            EditorPagePreview(
                                model.source(page), page,
                                previewEdge,
                                (if (compact) Modifier.height(compactPreviewHeight) else Modifier.weight(1f)).fillMaxWidth(),
                            )
                        }
                        AnimatedVisibility(
                            visible = page.pdfIndex != null && !page.preservesPdf,
                            modifier = Modifier.align(Alignment.CenterHorizontally),
                            enter = skyOpenPanel(),
                            exit = skyClosePanel(),
                        ) {
                            Text(
                                "PDF → изображение",
                                Modifier.padding(bottom = 4.dp).clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surface).padding(5.dp),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                    EditorTools(
                        model, page, enabled, filterColumns, actionSpacing,
                        onPaper = { paperMenu = true }, onTones = model::showTones,
                    )
                    AnimatedVisibility(
                        visible = multiplePages,
                        enter = skyOpenPanel(),
                        exit = skyClosePanel(),
                    ) {
                        key(model.activeDraft) { EditorPageStrip(model, enabled, selectedIndex) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val pdfLabel = if (condensed) Modifier.semantics { contentDescription = "Сохранить PDF" } else Modifier
                    SkyButton(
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
                        SkyMenu(expanded = menu, onDismissRequest = { menu = false }) {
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
                                    enabled = selectedIndex in 0 until pages.lastIndex,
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
            loadDrafts = model::drafts, active = model.activeDraft, onDismiss = { draftsOpen = false },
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

    val tones = model.pageEdit as? PageEditSession.Tones
    if (tones != null) {
        AdjustmentsDialog(model.source(tones.page), tones) { model.finishPageEdit(tones, it) }
    }

    if (navigatorOpen) {
        PageNavigator(
            pages = pages,
            active = selectedIndex,
            onDismiss = { navigatorOpen = false },
            onGo = { id ->
                navigatorOpen = false
                model.select(id)
            },
        )
    }

    if (imagesOpen) {
        ImageExportDialog(multiplePages = pages.size > 1, onDismiss = { imagesOpen = false }) { format, all ->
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
                SkyTextButton(enabled = filename != null, onClick = {
                    if (filename != null) {
                        shareName = null
                        onShare(filename)
                    }
                }) { Text("Поделиться") }
            },
            dismissButton = { SkyTextButton(onClick = { shareName = null }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun ImageExportDialog(multiplePages: Boolean, onDismiss: () -> Unit, onSave: (ExportFormat, Boolean) -> Unit) {
    val formats = listOf(ExportFormat.PNG, ExportFormat.JPEG)
    var format by rememberSaveable { mutableStateOf(ExportFormat.PNG) }
    var all by rememberSaveable { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val fontScale = LocalDensity.current.fontScale
    val shortScreen = configuration.screenHeightDp < 360 * fontScale
    val compactTitle = configuration.screenWidthDp < 320 * fontScale || shortScreen
    val landscape = configuration.screenWidthDp > configuration.screenHeightDp
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = !(shortScreen && landscape)),
        containerColor = MaterialTheme.colorScheme.surface,
        title = { Text(if (compactTitle) "Экспорт" else "Экспорт изображений") },
        text = {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val singleColumn = maxWidth.value / fontScale < 190f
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
            SkyButton(onClick = { onSave(format, all && multiplePages) }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Сохранить")
            }
        },
        dismissButton = {
            SkyTextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text("Отмена") }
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
