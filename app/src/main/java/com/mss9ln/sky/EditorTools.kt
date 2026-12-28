package com.mss9ln.sky

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorTools(
    model: SkyViewModel,
    page: Page,
    canEdit: Boolean,
    filterColumns: Int,
    actionSpacing: Dp,
    onPaper: () -> Unit,
    onTones: () -> Unit,
) {
    val expanded = model.editingToolsOpen
    val enabled = canEdit && expanded
    var picker by rememberSaveable(model.activeDraft) { mutableStateOf(false) }
    var chosen by rememberSaveable(model.activeDraft, stateSaver = PageSelectionSaver) {
        mutableStateOf(emptyList<String>())
    }
    var confirmRemove by rememberSaveable(model.activeDraft) { mutableStateOf(false) }
    val visibility = remember { MutableTransitionState(expanded) }.apply { targetState = expanded }
    LaunchedEffect(visibility.currentState, visibility.isIdle) {
        // Keep the selected tools visible until the panel finishes closing.
        if (visibility.isIdle && !visibility.currentState) chosen = emptyList()
    }
    val pages = model.pages
    val group = remember(chosen, pages) {
        if (chosen.isEmpty()) emptySet() else chosen.toSet().intersect(pages.mapTo(mutableSetOf(), Page::id))
    }
    val editingGroup = group.size > 1
    BackHandler(expanded && !picker && !confirmRemove) {
        if (editingGroup) chosen = emptyList() else model.toggleEditingTools()
    }
    val arrow = animateFloatAsState(if (expanded) 180f else 0f, skyTween(PANEL_OPEN_MS), label = "Editing tools arrow")
    Column(Modifier.fillMaxWidth()) {
        SkyTonalButton(
            onClick = model::toggleEditingTools,
            modifier = Modifier.align(Alignment.CenterHorizontally).heightIn(min = 48.dp),
            contentPadding = PaddingValues(horizontal = 12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_page_adjust), null, Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text("Редактирование", maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.size(20.dp).graphicsLayer { rotationZ = arrow.value })
        }
        AnimatedVisibility(
            visibleState = visibility,
            enter = skyOpenPanel(),
            exit = skyClosePanel(),
        ) {
            Column(
                Modifier.padding(top = 4.dp).animateContentSize(skyTween(PANEL_OPEN_MS)),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (editingGroup) {
                    Text("Выбрано ${group.size}", Modifier.align(Alignment.CenterHorizontally))
                } else {
                    Filters(
                        current = page.filter,
                        enabled = enabled,
                        columns = filterColumns,
                        canApplyToAll = remember(pages, page.filter, page.tones) {
                            pages.any { it.filter != page.filter || it.tones != page.tones }
                        },
                        onApplyToAll = if (pages.size > 1) model::applyAppearanceToAll else null,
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
                    if (pages.size > 1) {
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
                    SkyTextButton(
                        onClick = { model.show(SkyScreen.CLEANUP) }, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Очистить пятна" },
                    ) {
                        Icon(painterResource(R.drawable.ic_spot_cleanup), null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Пятна")
                    }
                    SkyTextButton(
                        onClick = { model.show(SkyScreen.MARKUP) }, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Filled.Edit, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Пометки")
                    }
                    SkyTextButton(
                        onClick = model::copyPageText, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Скопировать текст страницы" },
                    ) {
                        Icon(painterResource(R.drawable.ic_copy_text), null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("Текст")
                    }
                    SkyTextButton(
                        onClick = onPaper, enabled = enabled,
                        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "Формат страницы" },
                    ) {
                        val format = page.paperSize?.name ?: if (page.pdfIndex == null) model.preferences.paperSize.name else "Из файла"
                        Text("Формат · $format")
                    }
                    if (page.region != Crop.Full) {
                        SkyTextButton(onClick = model::toggleBookCurve, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(if (page.bookCurve == null) "Выпрямить" else "Сбросить выпрямление")
                        }
                    }
                }
            }
        }
    }

    if (picker && pages.size > 1) {
        PageSelectionDialog(pages, page.id, onDismiss = { picker = false }) { selected ->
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
                SkyTextButton(onClick = {
                    confirmRemove = false
                    chosen = emptyList()
                    model.removePages(group)
                }) { Text("Удалить") }
            },
            dismissButton = { SkyTextButton(onClick = { confirmRemove = false }) { Text("Отмена") } },
        )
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
            val background = animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                skyTween(130),
                label = "Filter selection",
            )
            Box(
                Modifier.weight(weight).heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .skyClickable(enabled = enabled, role = Role.Button) { onFilter(filter) }
                    .drawBehind { drawRect(background.value) }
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
            SkyTonalButton(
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
