package com.mss9ln.sky

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

// Camera2 reports ready=false both during a normal exposure and when opening has failed.
internal fun canRecoverCamera(ready: Boolean, shotPending: Boolean, canSwitchDraft: Boolean) =
    !ready && !shotPending && canSwitchDraft

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CaptureScreen(
    model: SkyViewModel,
    lensSheet: Boolean,
    onLensSheet: (Boolean) -> Unit,
    onOpen: () -> Unit,
    controlsProgress: () -> Float,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(context.hasCameraPermission()) }
    val activity = LocalActivity.current
    var useSettings by rememberSaveable { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        allowed = granted
        // Before the first request Android also reports no rationale.
        useSettings = !granted && activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == false
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                allowed = context.hasCameraPermission()
                if (allowed) useSettings = false
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    var refresh by remember { mutableIntStateOf(0) }
    val lenses by availableCameraLenses(allowed, refresh)
    val available = lenses.orEmpty()
    val requested = model.preferences.lens
    val chosen = available.preferredLens(requested)
    var ready by remember(chosen, refresh) { mutableStateOf(false) }
    var error by remember(chosen, refresh) { mutableStateOf<String?>(null) }
    var preview by remember(chosen, refresh) { mutableStateOf<CameraPreview?>(null) }
    var modeMenu by remember { mutableStateOf(false) }
    var torch by remember(chosen, refresh) { mutableStateOf(false) }
    var shotMode by remember { mutableStateOf(CaptureMode.PAGE) }
    var shotPending by remember(chosen, refresh) { mutableStateOf(false) }
    val mode = if (model.canSwitchCaptureMode) model.preferences.mode else CaptureMode.PAGE
    val book = mode == CaptureMode.BOOK
    val review = model.captureReview
    val cameraReady = ready && !shotPending && model.canSwitchDraft
    val gate = remember(chosen?.id, mode, model.preferences.autoShutter) { AutoCaptureGate() }
    fun canRecover() = canRecoverCamera(ready, shotPending, model.canSwitchDraft)
    fun canCapture() = ready && !shotPending && model.canSwitchDraft && !lensSheet && !modeMenu &&
        model.screen == SkyScreen.CAMERA && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)

    val capture: () -> Unit = {
        if (canCapture()) {
            shotMode = mode
            shotPending = preview?.capture() == true
            if (shotPending) error = null
        }
    }

    val autoCapture = model.preferences.autoShutter && model.canSwitchCaptureMode
    LaunchedEffect(preview, cameraReady, gate, autoCapture, lensSheet, modeMenu) {
        val camera = preview ?: return@LaunchedEffect
        if (!cameraReady || !autoCapture || lensSheet || modeMenu) return@LaunchedEffect
        gate.retry()
        val analysis = CameraAnalysis()
        var lastFrame = camera.frameNumber
        var wait = 150L
        try {
            while (isActive) {
                delay(wait)
                wait = AUTO_SAMPLE_PERIOD_MS
                val frameNumber = camera.frameNumber
                if (!canCapture()) continue
                if (frameNumber == lastFrame) {
                    gate.missedFrame()
                    continue
                }
                lastFrame = frameNumber
                val started = SystemClock.elapsedRealtime()
                val next = gate.snapshot()
                val trigger = analysis.evaluate(camera, next)
                wait = nextSampleDelay(SystemClock.elapsedRealtime() - started)
                if (!canCapture()) continue
                if (trigger == null) {
                    gate.missedFrame()
                    continue
                }
                gate.accept(next)
                if (trigger) capture()
            }
        } finally {
            analysis.close()
        }
    }

    // Keep ownership of the camera until its JPEG has been handed off and saved.
    BackHandler(shotPending || model.busy) {}

    LaunchedEffect(lensSheet, lenses) {
        if (lensSheet && lenses != null && available.size < 2) onLensSheet(false)
    }
    LaunchedEffect(chosen?.id, requested) {
        if (requested != null && chosen?.primary == true && chosen.id != requested) {
            model.showMessage("Объектив недоступен. Включена основная камера")
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF142231))) {
        val shortViewport = maxHeight < 264.dp
        if (allowed && chosen != null) {
            key(chosen, refresh) {
                LivePreview(
                    chosen,
                    onView = { preview = it },
                    onReady = {
                        ready = it
                        if (it) {
                            shotPending = false
                            error = null
                        }
                    },
                    onError = {
                        error = it
                        if (!ready) modeMenu = false
                    },
                    onPhoto = { file ->
                        shotPending = false
                        model.captured(file, shotMode, onSaved = gate::noteCapture, onFailed = gate::retry)
                    },
                    onTorch = { torch = it },
                    onCaptureFailed = {
                        shotPending = false
                        gate.retry()
                    },
                )
            }
        }
        if (allowed) CaptureGuides(ready && model.preferences.guides, ready && book)

        if (review != null) CaptureReviewOverlay(review, model::finishCaptureReview)

        Row(
            Modifier.fillMaxWidth().graphicsLayer {
                    val remaining = 1f - controlsProgress()
                    alpha = 1f - .55f * remaining
                    translationY = -10.dp.toPx() * remaining
                }
                .background(Brush.verticalGradient(listOf(Color(0xA0000000), Color.Transparent)))
                .safeDrawingPadding().padding(horizontal = 12.dp, vertical = if (shortViewport) 0.dp else 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (model.cameraBack) {
                SkyAction(Icons.Filled.Close, "К страницам", enabled = !shotPending && !model.busy, onClick = model::backFromCamera)
            } else {
                Text("Sky", color = Color.White, style = MaterialTheme.typography.titleLarge)
            }
            Row {
                if (chosen?.flash == true) {
                    val touch = remember { MutableInteractionSource() }
                    FilledTonalIconToggleButton(
                        checked = torch,
                        onCheckedChange = { preview?.setTorch(it) },
                        enabled = cameraReady,
                        modifier = Modifier.size(48.dp).skyPress(touch, pressedScale = .93f)
                            .semantics { contentDescription = "Подсветка" },
                        interactionSource = touch,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_torch),
                            null,
                            Modifier.size(24.dp),
                        )
                    }
                }
                SkyAction(Icons.Filled.Settings, "Настройки", enabled = !shotPending && !model.busy && review == null) {
                    model.show(SkyScreen.SETTINGS)
                }
            }
        }

        if (!allowed) {
            SkyButton(modifier = Modifier.align(Alignment.Center).padding(horizontal = 24.dp), onClick = {
                if (useSettings) {
                    val uri = Uri.fromParts("package", context.packageName, null)
                    try {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                    } catch (_: ActivityNotFoundException) {
                        useSettings = false
                        model.showMessage("Настройки недоступны")
                    }
                } else permission.launch(Manifest.permission.CAMERA)
            }) {
                Text(if (useSettings) "Открыть настройки" else "Разрешить камеру")
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .graphicsLayer {
                    val remaining = 1f - controlsProgress()
                    alpha = 1f - .55f * remaining
                    translationY = 10.dp.toPx() * remaining
                }
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB8000000))))
                .safeDrawingPadding().padding(horizontal = 16.dp, vertical = if (shortViewport) 4.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (shortViewport) 4.dp else 8.dp),
        ) {
            val problem = when {
                !allowed || shotPending || !model.canSwitchDraft -> null
                lenses?.isEmpty() == true -> "Камера недоступна"
                else -> error
            }
            if (problem != null) {
                Text(
                    problem,
                    Modifier.background(Color(0xCC000000), MaterialTheme.shapes.large)
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite },
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
            }
            val recover = problem != null && canRecover()
            if (chosen != null || recover) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (chosen != null && available.size > 1) {
                        SkyTonalButton(
                            onClick = { if (!shotPending) onLensSheet(true) },
                            enabled = !shotPending && !model.busy && review == null,
                            modifier = Modifier.weight(1f, fill = false).heightIn(min = 48.dp),
                        ) {
                            Text(
                                chosen.title,
                                Modifier.weight(1f, fill = false).padding(end = 4.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(Icons.Filled.KeyboardArrowDown, "Выбор камеры")
                        }
                    }
                    if (recover) {
                        val primary = available.firstOrNull { it.primary && it.id != chosen?.id }
                        SkyTonalButton(
                            onClick = {
                                // The preview may have resumed or accepted a shot since composition.
                                if (canRecover()) {
                                    if (primary == null) refresh++ else model.preferences.chooseLens(primary.id)
                                }
                            },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(if (primary == null) "Повторить" else "На основную") }
                    } else if (model.canSwitchCaptureMode) {
                        Box {
                            SkyTonalButton(
                                onClick = { modeMenu = true }, enabled = cameraReady,
                                modifier = Modifier.heightIn(min = 48.dp).animateContentSize(skyTween(150)).semantics {
                                    contentDescription = "Режим съёмки"
                                    if (book) stateDescription = mode.title
                                },
                            ) {
                                if (book) {
                                    Icon(painterResource(R.drawable.ic_book_mode), null, Modifier.size(24.dp))
                                } else {
                                    val title = if (mode == CaptureMode.CARD) {
                                        if (model.cardBackSide) "Оборот" else "Лицевая"
                                    } else mode.title
                                    Text(title, maxLines = 1)
                                }
                            }
                            SkyMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
                                CaptureMode.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.title) },
                                        trailingIcon = { if (option == mode) Icon(Icons.Filled.Check, "Выбран") },
                                        onClick = {
                                            modeMenu = false
                                            model.chooseCaptureMode(option)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            val shutterSize = if (shortViewport) 56.dp else 66.dp
            BoxWithConstraints(Modifier.fillMaxWidth().heightIn(min = shutterSize)) {
                val compact = maxWidth < 330.dp || LocalDensity.current.fontScale > 1.4f
                if (!model.cameraBack && review?.returnToEditor != true) {
                    Box(Modifier.align(Alignment.CenterStart)) {
                        if (compact) {
                            SkyAction(painterResource(R.drawable.ic_open_document), "Открыть", !shotPending && !model.busy, onClick = onOpen)
                        } else {
                            SkyTonalButton(onClick = onOpen, enabled = !shotPending && !model.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Открыть")
                            }
                        }
                    }
                }
                Box(Modifier.align(Alignment.Center)) {
                    Shutter(cameraReady, shutterSize, capture)
                }
                if (!model.cameraBack) {
                    SkyTonalButton(
                        onClick = { model.show(SkyScreen.EDITOR) },
                        enabled = !shotPending && !model.busy,
                        modifier = Modifier.align(Alignment.CenterEnd).heightIn(min = 48.dp)
                            .semantics { contentDescription = "Страницы" },
                        contentPadding = if (compact) PaddingValues(horizontal = 10.dp) else ButtonDefaults.ContentPadding,
                    ) { Text(model.pages.size.toString(), maxLines = 1) }
                }
            }
        }
    }

    if (lensSheet && chosen != null && available.size > 1) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        var selection by remember { mutableStateOf<Lens?>(null) }
        LaunchedEffect(selection) {
            val lens = selection ?: return@LaunchedEffect
            try {
                sheet.hide()
                if (lens.id == chosen.id && !ready) refresh++ else model.preferences.chooseLens(lens.id)
                onLensSheet(false)
            } finally {
                selection = null
            }
        }
        ModalBottomSheet(
            onDismissRequest = { onLensSheet(false) },
            sheetState = sheet,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Камера", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium)
                available.forEach { option ->
                    val selected = option.id == chosen.id
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .skyClickable(enabled = !shotPending, pressedScale = .98f) {
                                if (selection == null) selection = option
                            }.padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(option.title)
                        if (selected) Icon(Icons.Filled.Check, "Выбрано")
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePreview(
    lens: Lens,
    onView: (CameraPreview) -> Unit,
    onReady: (Boolean) -> Unit,
    onError: (String) -> Unit,
    onPhoto: (java.io.File) -> Unit,
    onTorch: (Boolean) -> Unit,
    onCaptureFailed: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ready by rememberUpdatedState(onReady)
    val error by rememberUpdatedState(onError)
    val photo by rememberUpdatedState(onPhoto)
    val torch by rememberUpdatedState(onTorch)
    val captureFailed by rememberUpdatedState(onCaptureFailed)
    val view = remember(context, lens.id) {
        CameraPreview(context, lens, { ready(it) }, { error(it) }, { photo(it) }, { torch(it) }, { captureFailed() })
    }

    AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
    DisposableEffect(view, owner) {
        val lifecycle = owner.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) view.resume()
            if (event == Lifecycle.Event.ON_PAUSE) view.pause()
        }
        onView(view)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            view.pause()
        }
    }
}

@Composable
private fun Shutter(enabled: Boolean, size: Dp, onClick: () -> Unit) {
    val touch = remember { MutableInteractionSource() }
    val fill = animateColorAsState(if (enabled) Color.White else Color(0x99FFFFFF), skyTween(135), label = "Shutter fill")
    Box(
        Modifier.size(size).clip(CircleShape)
            .clickable(touch, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Снять страницу" },
    ) {
        Box(
            Modifier.fillMaxSize().skyPress(touch, pressedScale = .91f)
                .clip(CircleShape).drawBehind { drawRect(fill.value) },
        )
    }
}

@Composable
private fun CaptureGuides(corners: Boolean, book: Boolean) {
    val frameAlpha = animateFloatAsState(if (corners) 1f else 0f, skyTween(170), label = "Frame guides")
    val spine = animateFloatAsState(if (book) 1f else 0f, skyTween(185), label = "Book guide")
    val density = LocalDensity.current
    val dashes = remember(density) {
        with(density) { PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())) }
    }
    Canvas(Modifier.fillMaxSize()) {
        val x = size.width * 0.12f
        val y = size.height * 0.24f
        val stroke = 2.dp.toPx()
        val corner = 24.dp.toPx()
        val alpha = frameAlpha.value
        if (alpha > 0f) {
            repeat(4) { index ->
                val left = index % 2 == 0
                val top = index < 2
                val start = Offset(if (left) x else size.width - x, if (top) y else size.height - y)
                val color = Color(0xC0CFE9FF)
                drawLine(color, start, start + Offset(if (left) corner else -corner, 0f), stroke, alpha = alpha)
                drawLine(color, start, start + Offset(0f, if (top) corner else -corner), stroke, alpha = alpha)
            }
        }
        val progress = spine.value
        if (progress > 0f) {
            val extent = Offset(0f, (center.y - y) * progress)
            drawLine(
                Color(0xE0CFE9FF), center - extent, center + extent,
                strokeWidth = stroke, pathEffect = dashes, alpha = progress,
            )
        }
    }
}
