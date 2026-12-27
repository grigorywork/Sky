package com.mss9ln.sky

import android.content.ActivityNotFoundException
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

private val LightColors = lightColorScheme(
    primary = Color(0xFF1765AE),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEEFF),
    onPrimaryContainer = Color(0xFF06335C),
    secondaryContainer = Color(0xFFDFEBF8),
    onSecondaryContainer = Color(0xFF233F5A),
    surface = Color(0xFFF3F8FD),
    surfaceVariant = Color(0xFFE4ECF6),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF9DCEFF),
    onPrimary = Color(0xFF0A2B48),
    primaryContainer = Color(0xFF123D64),
    onPrimaryContainer = Color(0xFFDBEEFF),
    secondaryContainer = Color(0xFF2A4762),
    onSecondaryContainer = Color(0xFFE2EFFF),
    surface = Color(0xFF122132),
    surfaceVariant = Color(0xFF263B50),
)
private val SkyBlueColors = lightColorScheme(
    primary = Color(0xFF365E87),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC9E4FA),
    onPrimaryContainer = Color(0xFF183D5B),
    secondaryContainer = Color(0xFFD8EAF8),
    onSecondaryContainer = Color(0xFF2C4965),
    background = Color(0xFFEAF4FC),
    onBackground = Color(0xFF172E42),
    surface = Color(0xFFEAF4FC),
    onSurface = Color(0xFF172E42),
    surfaceVariant = Color(0xFFDCEBF7),
    onSurfaceVariant = Color(0xFF344E64),
    surfaceContainer = Color(0xFFE2F0FA),
    surfaceContainerHigh = Color(0xFFD9EAF8),
)

@Composable
internal fun SkyApp(model: SkyViewModel) {
    val context = LocalContext.current
    val isDark = when (model.preferences.appearance) {
        Appearance.SYSTEM -> isSystemInDarkTheme()
        Appearance.LIGHT, Appearance.SKY_BLUE -> false
        Appearance.DARK -> true
    }
    val snackbar = remember { SnackbarHostState() }
    var lensSheet by rememberSaveable { mutableStateOf(false) }

    val darkSystemBars = isDark || model.screen == SkyScreen.CAMERA
    LaunchedEffect(context, darkSystemBars) {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (darkSystemBars) {
            SystemBarStyle.dark(transparent)
        } else {
            SystemBarStyle.light(transparent, 0x66000000)
        }
        (context as? ComponentActivity)?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    val openFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        model.queueImport(it)
    }
    val appendFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) {
        model.finishAppend(it)
    }
    val galleryPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = GalleryCopy.canSave(context)
        model.preferences.keepGalleryCopies(granted)
        if (!granted) model.showMessage("Галерея недоступна")
    }
    val toggleGallery: () -> Unit = {
        if (!model.preferences.galleryCopies && !GalleryCopy.canSave(context)) {
            galleryPermission.launch(GalleryCopy.legacyPermissions)
        } else {
            model.preferences.keepGalleryCopies(!model.preferences.galleryCopies)
        }
    }
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.PDF.mime)) {
        model.finishExport(it, ExportFormat.PDF)
    }
    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.PNG.mime)) {
        model.finishExport(it, ExportFormat.PNG)
    }
    val saveJpeg = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ExportFormat.JPEG.mime)) {
        model.finishExport(it, ExportFormat.JPEG)
    }
    val saveFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        model.finishExport(it)
    }

    fun openPicker(onFailure: () -> Unit = {}, launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            onFailure()
            model.showMessage("Выбор файлов недоступен")
        }
    }

    val exportPdf = {
        if (model.stageExport(ExportFormat.PDF, all = true)) {
            openPicker(model::cancelExport) { savePdf.launch(model.preferences.nextFileStem() + ".pdf") }
        }
    }
    val append = {
        if (model.stageAppend()) {
            openPicker(model::cancelAppend) { appendFiles.launch(arrayOf("image/*", "application/pdf")) }
        }
    }
    val exportImages: (ExportFormat, Boolean) -> Unit = { format, all ->
        if (model.stageExport(format, all)) {
            openPicker(model::cancelExport) {
                when {
                    all -> saveFolder.launch(null)
                    format == ExportFormat.PNG -> savePng.launch("Sky.png")
                    else -> saveJpeg.launch("Sky.jpg")
                }
            }
        }
    }

    BackHandler(model.screen != SkyScreen.CAMERA || lensSheet || model.cameraBack) {
        when (model.screen) {
            SkyScreen.CAMERA -> if (lensSheet) lensSheet = false else model.backFromCamera()
            SkyScreen.EDITOR -> model.show(SkyScreen.CAMERA)
            SkyScreen.CROP, SkyScreen.CLEANUP, SkyScreen.MARKUP -> model.show(SkyScreen.EDITOR)
            SkyScreen.SETTINGS -> model.backFromSettings()
        }
    }

    LaunchedEffect(model.message) {
        val message = model.message ?: return@LaunchedEffect
        snackbar.showSnackbar(message)
        if (model.message == message) model.clearMessage()
    }
    val editUndo = model.editUndo.takeIf { model.screen == SkyScreen.EDITOR }
    LaunchedEffect(editUndo) {
        val change = editUndo ?: return@LaunchedEffect
        when (snackbar.showSnackbar(change.message, "Отменить", duration = SnackbarDuration.Long)) {
            SnackbarResult.ActionPerformed -> model.undoEdit(change)
            SnackbarResult.Dismissed -> model.dismissEditUndo(change)
        }
    }
    LaunchedEffect(model.preparedShare) {
        val uri = model.preparedShare ?: return@LaunchedEffect
        try {
            openPdfShare(context, uri)
        } catch (_: ActivityNotFoundException) {
            model.showMessage("Нет приложения для отправки")
        } finally {
            model.clearShare()
        }
    }

    val colors = when {
        model.preferences.appearance == Appearance.SKY_BLUE -> SkyBlueColors
        isDark -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize()) {
                val destination = model.screen
                var previous by remember { mutableStateOf(destination) }
                val direction = remember(destination) { if (destination.ordinal < previous.ordinal) -1 else 1 }
                val layoutDirection = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
                val entry = remember(destination) { Animatable(if (previous == destination) 1f else 0f) }
                LaunchedEffect(entry) {
                    previous = destination
                    entry.animateTo(1f, skyTween(SCREEN_MOTION_MS))
                }
                val screenMotion = if (destination == SkyScreen.CAMERA) Modifier else Modifier.graphicsLayer {
                    val remaining = 1f - entry.value
                    alpha = 1f - .16f * remaining
                    translationX = 8.dp.toPx() * direction * layoutDirection * remaining
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                }
                // Remove the previous screen immediately so camera and preview decoders have one owner.
                key(destination) {
                    Box(Modifier.fillMaxSize().then(screenMotion)) {
                        SkyDestination(
                            model = model,
                            destination = destination,
                            lensSheet = lensSheet,
                            onLensSheet = { lensSheet = it },
                            cameraControls = { entry.value },
                            onOpen = { openPicker { openFiles.launch(arrayOf("image/*", "application/pdf")) } },
                            onAppend = append,
                            onPdf = exportPdf,
                            onImages = exportImages,
                            onToggleGallery = toggleGallery,
                        )
                    }
                }

                var showProgress by remember { mutableStateOf(false) }
                LaunchedEffect(model.busy) {
                    if (model.busy) delay(150)
                    showProgress = model.busy
                }
                AnimatedVisibility(
                    visible = showProgress,
                    modifier = Modifier.align(Alignment.TopCenter).safeDrawingPadding(),
                    enter = fadeIn(skyTween(150)),
                    exit = fadeOut(skyTween(110)),
                ) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                SnackbarHost(
                    snackbar,
                    Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 62.dp, start = 8.dp, end = 8.dp),
                )
            }
        }

        val pendingImport = model.pendingImport
        if (pendingImport != null && model.readyForImport) {
            if (pendingImport.append || model.pages.isEmpty()) {
                LaunchedEffect(pendingImport) { model.import(add = pendingImport.append) }
            } else {
                AlertDialog(
                    onDismissRequest = model::cancelImport,
                    title = { Text("Открыть файл") },
                    text = { Text("Добавить к текущему или открыть отдельно?") },
                    confirmButton = { SkyTextButton(onClick = { model.import(add = true) }) { Text("Добавить") } },
                    dismissButton = { SkyTextButton(onClick = { model.import(add = false) }) { Text("Новый документ") } },
                )
            }
        }
    }
}

@Composable
private fun SkyDestination(
    model: SkyViewModel,
    destination: SkyScreen,
    lensSheet: Boolean,
    onLensSheet: (Boolean) -> Unit,
    cameraControls: () -> Float,
    onOpen: () -> Unit,
    onAppend: () -> Unit,
    onPdf: () -> Unit,
    onImages: (ExportFormat, Boolean) -> Unit,
    onToggleGallery: () -> Unit,
) {
    when (destination) {
        SkyScreen.CAMERA -> CaptureScreen(
            model = model,
            lensSheet = lensSheet,
            onLensSheet = onLensSheet,
            onOpen = onOpen,
            controlsProgress = cameraControls,
        )
        SkyScreen.EDITOR -> EditorScreen(
            model = model,
            onOpen = onOpen,
            onAppend = onAppend,
            onPdf = onPdf,
            onImages = onImages,
            onShare = model::share,
        )
        SkyScreen.CROP -> model.current?.let { page ->
            CropScreen(
                original = model.source(page),
                page = page,
                onClose = { model.show(SkyScreen.EDITOR) },
                onDone = { crop, perspective ->
                    model.crop(crop, perspective)
                    model.show(SkyScreen.EDITOR)
                },
            )
        }
        SkyScreen.CLEANUP -> model.current?.let { page ->
            SpotEditor(
                file = model.source(page),
                page = page,
                onDismiss = { model.show(SkyScreen.EDITOR) },
                onDone = { spots ->
                    model.clean(spots)
                    model.show(SkyScreen.EDITOR)
                },
            )
        }
        SkyScreen.MARKUP -> model.current?.let { page ->
            MarkupEditor(
                file = model.source(page),
                page = page,
                onDismiss = { model.show(SkyScreen.EDITOR) },
                onDone = { marks ->
                    model.annotate(marks)
                    model.show(SkyScreen.EDITOR)
                },
            )
        }
        SkyScreen.SETTINGS -> SettingsScreen(
            preferences = model.preferences,
            onBack = model::backFromSettings,
            onMessage = model::showMessage,
            canClearCache = !model.busy,
            onClearCache = model::clearCache,
            onToggleGallery = onToggleGallery,
            onToggleOcr = model::toggleOcr,
        )
    }
}
