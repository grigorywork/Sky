package com.mss9ln.sky

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import java.io.File

@Composable
internal fun PaperSizeDialog(
    file: File,
    page: Page,
    defaultSize: PaperSize,
    onDismiss: () -> Unit,
    onDone: (PaperSize?) -> Unit,
) {
    var selected by rememberSaveable(page.id) { mutableStateOf(page.paperSize) }
    val result by pageBitmap(file, page, 210)
    val bitmap = result?.getOrNull()
    val landscape = bitmap != null && bitmap.width > bitmap.height
    val paper = selected ?: defaultSize.takeIf { page.pdfIndex == null }
    val dimensions = paper?.points(landscape)
    val aspect = dimensions?.let { it.width / it.height }
        ?: bitmap?.let { it.width.toFloat() / it.height } ?: .707f
    val heightMm = paper?.let { if (landscape) it.widthMm else it.heightMm }
    val compact = LocalConfiguration.current.screenHeightDp < 540 || LocalDensity.current.fontScale > 1.35f
    val previewFrame = if (compact) 76.dp else 142.dp
    val previewHeight = (if (heightMm == null) 94.dp else (94f * heightMm / 297f).coerceIn(66f, 132f).dp)
        .coerceAtMost(previewFrame - 8.dp)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Формат страницы") },
        text = {
            Column(
                Modifier.heightIn(max = 348.dp).verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.fillMaxWidth().height(previewFrame).clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.padding(horizontal = 8.dp).height(previewHeight).aspectRatio(aspect, matchHeightConstraintsFirst = true)
                            .clip(RoundedCornerShape(2.dp)).background(Color.White),
                    ) {
                        bitmap?.let {
                            Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                    }
                }
                if (paper != null) {
                    val widthMm = if (landscape) paper.heightMm else paper.widthMm
                    Text(
                        "$widthMm × $heightMm мм",
                        Modifier.padding(vertical = 6.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
                PaperSize.entries.chunked(3).forEach { sizes ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        sizes.forEach { size ->
                            FilterChip(
                                selected = size == paper,
                                onClick = { selected = size },
                                label = { Text(size.name) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            )
                        }
                    }
                }
                if (selected != null || page.pdfIndex != null) {
                    TextButton(onClick = { selected = null }, enabled = selected != null) {
                        Text(if (page.pdfIndex == null) "По умолчанию" else "Из файла")
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(selected) }) { Text("Готово") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
