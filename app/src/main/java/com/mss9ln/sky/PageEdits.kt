package com.mss9ln.sky

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun AdjustmentsDialog(file: File, edit: PageEditSession.Tones, onFinish: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onFinish(false) },
        title = { Text("Яркость и контраст") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                PreviewImage(file, edit.result(), 420, Modifier.fillMaxWidth().height(126.dp))
                ToneSlider("Яркость", edit.brightness) { edit.brightness = it }
                ToneSlider("Контраст", edit.contrast) { edit.contrast = it }
            }
        },
        confirmButton = { SkyTextButton(onClick = { onFinish(true) }) { Text("Готово") } },
        dismissButton = { SkyTextButton(onClick = { onFinish(false) }) { Text("Отмена") } },
    )
}

@Composable
private fun ToneSlider(label: String, value: Float, onChange: (Float) -> Unit) {
    Text(label, Modifier.clearAndSetSemantics {})
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = -60f..60f,
        modifier = Modifier.semantics {
            contentDescription = label
            stateDescription = value.roundToInt().toString()
        },
    )
}

@Composable
internal fun PageNavigator(
    pages: List<Page>,
    active: Int,
    onDismiss: () -> Unit,
    onGo: (String) -> Unit,
) {
    var number by rememberSaveable { mutableStateOf((active + 1).toString()) }
    val target = number.toIntOrNull()?.let { pages.getOrNull(it - 1)?.id }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("К странице") },
        text = {
            OutlinedTextField(
                value = number,
                onValueChange = { if (it.all(Char::isDigit)) number = it },
                label = { Text("Номер страницы") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
            )
        },
        confirmButton = {
            SkyTextButton(onClick = { target?.let(onGo) }, enabled = target != null) { Text("Перейти") }
        },
        dismissButton = { SkyTextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

internal val PageSelectionSaver = Saver<List<String>, ArrayList<String>>(
    save = { ArrayList(it) },
    restore = { it.toList() },
)

@Composable
internal fun PageSelectionDialog(
    pages: List<Page>,
    current: String,
    onDismiss: () -> Unit,
    onDone: (List<String>) -> Unit,
) {
    var chosen by rememberSaveable(stateSaver = PageSelectionSaver) { mutableStateOf(listOf(current)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Выбрать страницы") },
        text = {
            LazyColumn(Modifier.heightIn(max = 265.dp)) {
                itemsIndexed(pages, key = { _, page -> page.id }) { index, page ->
                    val checked = page.id in chosen
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, role = Role.Checkbox) { select ->
                            chosen = if (select) chosen + page.id else chosen - page.id
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Checkbox(checked, onCheckedChange = null)
                        Text("Страница ${index + 1}")
                    }
                }
            }
        },
        confirmButton = { SkyTextButton(onClick = { onDone(chosen) }, enabled = chosen.size > 1) { Text("Готово") } },
        dismissButton = { SkyTextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
