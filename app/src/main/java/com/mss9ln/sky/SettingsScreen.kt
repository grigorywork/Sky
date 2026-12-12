package com.mss9ln.sky

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap

@Composable
internal fun SettingsScreen(
    preferences: SkyPreferences,
    onBack: () -> Unit,
    onMessage: (String) -> Unit,
    canClearCache: Boolean,
    onClearCache: () -> Unit,
    onToggleGallery: () -> Unit,
    onToggleOcr: () -> Unit,
) {
    var open by rememberSaveable { mutableStateOf("Камера") }
    var about by rememberSaveable { mutableStateOf(false) }
    var themes by remember { mutableStateOf(false) }
    var paperMenu by remember { mutableStateOf(false) }
    var nameMenu by remember { mutableStateOf(false) }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            SkyAction(Icons.AutoMirrored.Filled.ArrowBack, "Назад", onClick = onBack)
            Text("Настройки", style = MaterialTheme.typography.titleLarge)
        }
        SettingsGroup("Камера", open, { open = it }) {
            Setting("Рамка", onClick = preferences::toggleGuides) {
                Switch(checked = preferences.guides, onCheckedChange = null)
            }
            Setting("Автообрезка", onClick = preferences::toggleAutoCrop) {
                Switch(checked = preferences.autoCrop, onCheckedChange = null)
            }
            Setting("Автоспуск", onClick = preferences::toggleAutoShutter) {
                Switch(checked = preferences.autoShutter, onCheckedChange = null)
            }
        }
        SettingsGroup("PDF", open, { open = it }) {
            Box {
                Setting("Формат", onClick = { paperMenu = true }) { Text(preferences.paperSize.name) }
                DropdownMenu(expanded = paperMenu, onDismissRequest = { paperMenu = false }) {
                    PaperSize.entries.forEach { size ->
                        DropdownMenuItem(
                            text = { Text(size.name) },
                            onClick = {
                                preferences.choosePaperSize(size)
                                paperMenu = false
                            },
                        )
                    }
                }
            }
            Setting("Качество", onClick = preferences::toggleQuality) {
                Text(if (preferences.quality) "Высокое" else "Обычное")
            }
            Box {
                Setting("Имя файла", onClick = { nameMenu = true }) { Text(preferences.fileNameTemplate.title) }
                DropdownMenu(expanded = nameMenu, onDismissRequest = { nameMenu = false }) {
                    PdfNameTemplate.entries.forEach { template ->
                        DropdownMenuItem(text = { Text(template.title) }, onClick = {
                            preferences.chooseFileName(template)
                            nameMenu = false
                        })
                    }
                }
            }
            Setting("Поиск по тексту", enabled = canClearCache, onClick = onToggleOcr) {
                Switch(checked = preferences.searchablePdf, onCheckedChange = null)
            }
            Setting("Номера страниц", onClick = preferences::togglePageNumbers) {
                Switch(checked = preferences.pageNumbers, onCheckedChange = null)
            }
        }
        SettingsGroup("Внешний вид", open, { open = it }) {
            Box {
                Setting("Тема", onClick = { themes = true }) { Text(preferences.appearance.title) }
                DropdownMenu(expanded = themes, onDismissRequest = { themes = false }) {
                    Appearance.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(option.title) }, onClick = {
                            preferences.chooseAppearance(option)
                            themes = false
                        })
                    }
                }
            }
            LauncherIconSetting(onMessage)
        }
        SettingsGroup("Хранилище", open, { open = it }) {
            Setting("Фото в галерею", enabled = canClearCache, onClick = onToggleGallery) {
                Switch(checked = preferences.galleryCopies, onCheckedChange = null)
            }
            Setting("Очистить кэш", enabled = canClearCache, onClick = onClearCache) {}
        }
        TextButton(onClick = { about = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.about))
        }
    }

    if (about) {
        AlertDialog(
            onDismissRequest = { about = false },
            title = { Text(stringResource(R.string.app_name)) },
            text = { Text(stringResource(R.string.author)) },
            confirmButton = {
                TextButton(onClick = { about = false }) { Text(stringResource(R.string.done)) }
            },
        )
    }
}

@Composable
private fun LauncherIconSetting(onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var active by remember(context) { mutableStateOf(LauncherIcon.current(context)) }
    Box {
        Setting("Ярлык", onClick = { menu = true }) { Text(active.title) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            LauncherIcon.entries.forEach { icon ->
                val preview = remember(icon, context) {
                    ContextCompat.getDrawable(context, icon.preview)?.toBitmap(96, 96)?.asImageBitmap()
                }
                DropdownMenuItem(
                    text = { Text(icon.title) },
                    leadingIcon = { preview?.let { Image(it, null, Modifier.size(32.dp)) } },
                    trailingIcon = { if (icon == active) Icon(Icons.Filled.Check, "Выбран") },
                    onClick = {
                        menu = false
                        if (icon != active) {
                            try {
                                icon.applyTo(context)
                                active = icon
                            } catch (_: RuntimeException) {
                                active = LauncherIcon.current(context)
                                onMessage("Ярлык не изменился")
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SettingsGroup(
    title: String,
    open: String,
    toggle: (String) -> Unit,
    content: @Composable () -> Unit,
) {
    val expanded = title == open
    val arrow by animateFloatAsState(if (expanded) 180f else 0f, tween(170), label = "Settings arrow")
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Setting(title, onClick = { toggle(if (expanded) "" else title) }) {
            Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.graphicsLayer { rotationZ = arrow })
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(tween(190), expandFrom = Alignment.Top) + fadeIn(tween(150)),
            exit = shrinkVertically(tween(150), shrinkTowards = Alignment.Top) + fadeOut(tween(100)),
        ) { Column { content() } }
    }
}

@Composable
private fun Setting(label: String, enabled: Boolean = true, onClick: () -> Unit, value: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        value()
    }
}
