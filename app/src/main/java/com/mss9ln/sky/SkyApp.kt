package com.mss9ln.sky

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

private val LightColors = lightColorScheme(
    primary = Color(0xFF1765AE),
    primaryContainer = Color(0xFFDCEEFF),
    onPrimaryContainer = Color(0xFF06335C),
    surface = Color(0xFFF3F8FD),
    surfaceVariant = Color(0xFFE4ECF6),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9DCEFF),
    primaryContainer = Color(0xFF123D64),
    onPrimaryContainer = Color(0xFFDBEEFF),
    surface = Color(0xFF122132),
    surfaceVariant = Color(0xFF263B50),
)

@Composable
internal fun SkyApp(model: SkyViewModel) {
    val context = LocalContext.current
    val isDark = when (model.preferences.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT -> false
        Appearance.DARK -> true
    }
    val snackbar = remember { SnackbarHostState() }
    var lensSheet by rememberSaveable { mutableStateOf(false) }
    var diskShare by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(isDark, model.screen) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (isDark || model.screen == SkyScreen.CAMERA) {
            SystemBarStyle.dark(transparent)
        } else {
            SystemBarStyle.light(transparent, 0x66000000)
        }
        (context as? ComponentActivity)?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    val openFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        model.queueImport(it)
    }
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.PDF.mime)) {
        model.finishExport(it)
    }
    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.PNG.mime)) {
        model.finishExport(it)
    }
    val saveJpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.JPEG.mime)) {
        model.finishExport(it)
    }
    val saveFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        model.finishExport(it, intoFolder = true)
    }

    val exportPdf = {
        if (model.stageExport(ExportFormat.PDF, all = true)) savePdf.launch("Sky.pdf")
    }
    val exportImages: (ExportFormat, Boolean) -> Unit = { format, all ->
        if (model.stageExport(format, all)) {
            when {
                all -> saveFolder.launch(null)
                format == ExportFormat.PNG -> savePng.launch("Sky.png")
                else -> saveJpeg.launch("Sky.jpg")
            }
        }
    }

    BackHandler(model.screen != SkyScreen.CAMERA || lensSheet || model.cameraBack) {
        when (model.screen) {
            SkyScreen.CAMERA -> if (lensSheet) lensSheet = false else model.backFromCamera()
            SkyScreen.EDITOR -> model.show(SkyScreen.CAMERA)
            SkyScreen.CROP -> model.show(SkyScreen.EDITOR)
            SkyScreen.SETTINGS -> model.show(model.settingsBack)
        }
    }

    LaunchedEffect(model.message) {
        val message = model.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        if (model.message == message) model.clearMessage()
    }
    LaunchedEffect(model.shareUri) {
        val file = model.shareUri ?: return@LaunchedEffect
        val send = Intent(Intent.ACTION_SEND).apply {
            type = ExportFormat.PDF.mime
            putExtra(Intent.EXTRA_STREAM, file)
            clipData = ClipData.newRawUri("Sky PDF", file)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            if (diskShare) {
                send.setPackage("ru.yandex.disk")
                context.startActivity(send)
            } else {
                context.startActivity(Intent.createChooser(send, null))
            }
        } catch (_: ActivityNotFoundException) {
            if (diskShare) {
                model.showMessage("Выберите Яндекс Диск в хранилищах")
                exportPdf()
            } else {
                model.showMessage("Нет приложения для отправки")
            }
        } finally {
            model.clearShare()
        }
    }

    MaterialTheme(colorScheme = if (isDark) DarkColors else LightColors) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                when (model.screen) {
                    SkyScreen.CAMERA -> CaptureScreen(
                        model = model,
                        lensSheet = lensSheet,
                        onLensSheet = { lensSheet = it },
                        onOpen = { openFiles.launch(arrayOf("image/*", "application/pdf")) },
                    )
                    SkyScreen.EDITOR -> EditorScreen(
                        model = model,
                        onOpen = { openFiles.launch(arrayOf("image/*", "application/pdf")) },
                        onPdf = exportPdf,
                        onImages = exportImages,
                        onShare = { diskShare = false; model.share() },
                        onDisk = { diskShare = true; model.share() },
                    )
                    SkyScreen.CROP -> model.current?.let { page ->
                        CropScreen(
                            original = model.source(page),
                            page = page,
                            onClose = { model.show(SkyScreen.EDITOR) },
                            onDone = { crop ->
                                model.crop(crop)
                                model.show(SkyScreen.EDITOR)
                            },
                        )
                    }
                    SkyScreen.SETTINGS -> SettingsScreen(
                        preferences = model.preferences,
                        lensName = model.preferences.lens?.let { key ->
                            remember(key) { runCatching { CameraCatalog.read(context).find { it.id == key }?.title }.getOrNull() }
                        } ?: "Основная",
                        onBack = { model.show(model.settingsBack) },
                        onLenses = { model.show(SkyScreen.CAMERA); lensSheet = true },
                    )
                }

                if (model.busy) {
                    LinearProgressIndicator(
                        Modifier.align(Alignment.TopCenter).safeDrawingPadding().fillMaxWidth(),
                    )
                }
                SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 78.dp))
            }
        }

        if (model.pendingImport != null && !model.busy && model.pendingExport == null) {
            if (model.pages.isEmpty()) {
                LaunchedEffect(model.pendingImport) { model.import(add = false) }
            } else {
                AlertDialog(
                    onDismissRequest = model::cancelImport,
                    title = { Text("Открыть файл") },
                    text = { Text("Новый документ заменит текущий черновик.") },
                    confirmButton = { TextButton(onClick = { model.import(add = true) }) { Text("Добавить") } },
                    dismissButton = { TextButton(onClick = { model.import(add = false) }) { Text("Новый документ") } },
                )
            }
        }
    }
}
