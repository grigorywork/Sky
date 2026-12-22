package com.mss9ln.sky

import android.Manifest
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val REVIEW_LENGTH_MS = 2_000L
private const val REVIEW_EXIT_MS = 150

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
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = context.hasCameraPermission()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val lenses by availableCameraLenses(allowed)
    val available = lenses.orEmpty()
    val chosen = available.preferredLens(model.preferences.lens)
    var ready by remember(chosen?.id) { mutableStateOf(false) }
    var error by remember(chosen?.id) { mutableStateOf<String?>(null) }
    var preview by remember(chosen?.id) { mutableStateOf<CameraPreview?>(null) }
    var modeMenu by remember { mutableStateOf(false) }
    var torch by remember(chosen?.id) { mutableStateOf(false) }
    var shotMode by remember { mutableStateOf(CaptureMode.PAGE) }
    var shotPending by remember(chosen?.id) { mutableStateOf(false) }
    val mode = if (model.canSwitchCaptureMode) model.preferences.mode else CaptureMode.PAGE
    val book = mode == CaptureMode.BOOK
    val review = model.captureReview
    val cameraReady = ready && !shotPending && !model.busy && review == null
    val gate = remember(chosen?.id, mode, model.preferences.autoShutter) { AutoCaptureGate() }
    val capture: () -> Unit = {
        if (ready && !shotPending && !model.busy && model.captureReview == null && !lensSheet && !modeMenu) {
            shotMode = mode
            shotPending = preview?.capture() == true
        }
    }

    val autoCapture = model.preferences.autoShutter && model.canSwitchCaptureMode
    LaunchedEffect(preview, cameraReady, gate, autoCapture, lensSheet, modeMenu) {
        val camera = preview ?: return@LaunchedEffect
        if (!cameraReady || !autoCapture || lensSheet || modeMenu) return@LaunchedEffect
        var bitmap: Bitmap? = null
        var lastFrame = 0L
        try {
            while (isActive) {
                delay(340)
                val frameNumber = camera.frameNumber
                if (frameNumber == lastFrame || shotPending || model.busy || model.captureReview != null) continue
                lastFrame = frameNumber
                val frame = runCatching { camera.analysisFrame(bitmap) }.getOrNull() ?: continue
                if (frame !== bitmap) {
                    bitmap?.recycle()
                    bitmap = frame
                }
                val sample = withContext(Dispatchers.Default) {
                    CaptureSample.from(PageImages.frameLight(frame), frame.width, frame.height)
                }
                if (gate.ready(sample)) capture()
            }
        } finally {
            bitmap?.recycle()
        }
    }

    LaunchedEffect(lensSheet, lenses) {
        if (lensSheet && lenses != null && available.size < 2) onLensSheet(false)
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF142231))) {
        val shortViewport = maxHeight < 264.dp
        if (allowed && chosen != null) {
            key(chosen.id) {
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
                    onError = { error = it },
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
        if (allowed && ready && review == null) CaptureGuides(model.preferences.guides, book)

        if (review != null) {
            val bitmap = review.image
            val reveal = remember(review.pageId) { Animatable(0f) }
            LaunchedEffect(review.pageId) {
                if (bitmap != null) {
                    val systemScale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                    val reviewMotion = object : MotionDurationScale {
                        override val scaleFactor = systemScale.coerceIn(0f, 1f)
                    }
                    withContext(reviewMotion) {
                        if (reviewMotion.scaleFactor == 0f) {
                            reveal.snapTo(1f)
                            delay(REVIEW_LENGTH_MS)
                        } else {
                            reveal.animateTo(1f, tween(120))
                            val exit = (REVIEW_EXIT_MS * reviewMotion.scaleFactor).toLong()
                            withTimeoutOrNull(REVIEW_LENGTH_MS) {
                                delay(REVIEW_LENGTH_MS - exit)
                                reveal.animateTo(0f, tween(REVIEW_EXIT_MS))
                                awaitCancellation()
                            }
                        }
                    }
                }
                model.finishCaptureReview(review.pageId)
            }
            if (bitmap != null) {
                val blurred by produceState(false, bitmap) {
                    value = withContext(Dispatchers.Default) { PageImages.mayBeBlurred(bitmap) }
                }
                Image(
                    bitmap.asImageBitmap(), "Снимок",
                    Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value }.background(Color.Black),
                    contentScale = ContentScale.Fit,
                )
                if (blurred) {
                    Text(
                        "Возможен смаз",
                        Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 58.dp)
                            .graphicsLayer { alpha = reveal.value }
                            .background(Color(0xE6223443), MaterialTheme.shapes.large)
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = Color.White,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().graphicsLayer { alpha = .45f + .55f * controlsProgress() }
                .background(Brush.verticalGradient(listOf(Color(0xA0000000), Color.Transparent)))
                .safeDrawingPadding().padding(horizontal = 12.dp, vertical = if (shortViewport) 0.dp else 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (model.cameraBack) {
                SkyAction(Icons.Filled.Close, "К страницам", onClick = model::backFromCamera)
            } else {
                Text("Sky", color = Color.White, style = MaterialTheme.typography.titleLarge)
            }
            Row {
                if (chosen?.flash == true) {
                    FilledTonalIconToggleButton(
                        checked = torch,
                        onCheckedChange = { preview?.setTorch(it) },
                        enabled = cameraReady,
                        modifier = Modifier.size(48.dp).semantics { contentDescription = "Подсветка" },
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

        Column(
            Modifier.align(Alignment.Center).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                !allowed -> Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) {
                    Text("Разрешить камеру")
                }
                error != null -> {
                    Text(
                        requireNotNull(error),
                        Modifier.background(Color(0xCC000000), MaterialTheme.shapes.large)
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                    if (!ready && chosen?.primary == false) {
                        available.firstOrNull(Lens::primary)?.let { primary ->
                            FilledTonalButton(
                                onClick = { model.preferences.chooseLens(primary.id) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) { Text("На основную") }
                        }
                    }
                }
                lenses != null && available.isEmpty() -> Text("Камера недоступна", color = Color.White)
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .graphicsLayer { alpha = .45f + .55f * controlsProgress() }
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB8000000))))
                .safeDrawingPadding().padding(horizontal = 16.dp, vertical = if (shortViewport) 4.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (shortViewport) 4.dp else 8.dp),
        ) {
            if (chosen != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (available.size > 1) {
                        FilledTonalButton(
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
                    if (model.canSwitchCaptureMode) {
                        Box {
                            FilledTonalButton(
                                onClick = { modeMenu = true }, enabled = cameraReady,
                                modifier = Modifier.heightIn(min = 48.dp).semantics {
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
                            DropdownMenu(expanded = modeMenu, onDismissRequest = { modeMenu = false }) {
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
                            FilledTonalButton(onClick = onOpen, enabled = !shotPending && !model.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text("Открыть")
                            }
                        }
                    }
                }
                Box(Modifier.align(Alignment.Center)) {
                    Shutter(cameraReady, shutterSize, capture)
                }
                if (!model.cameraBack) {
                    FilledTonalButton(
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
        ModalBottomSheet(
            onDismissRequest = { onLensSheet(false) },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Камера", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium)
                available.forEach { option ->
                    val selected = option.id == chosen.id
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = !shotPending) {
                            model.preferences.chooseLens(option.id)
                            onLensSheet(false)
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
    val pressed by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) .92f else 1f, tween(140), label = "Shutter press")
    val fill by animateColorAsState(if (enabled) Color.White else Color(0x99FFFFFF), tween(170), label = "Shutter fill")
    Box(
        Modifier.size(size).clip(CircleShape)
            .clickable(touch, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Снять страницу" },
    ) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = scale
                scaleY = scale
            }.clip(CircleShape).background(fill),
        )
    }
}

@Composable
private fun CaptureGuides(corners: Boolean, book: Boolean) {
    Canvas(Modifier.fillMaxSize()) {
        val x = size.width * 0.12f
        val y = size.height * 0.24f
        val stroke = 2.dp.toPx()
        val corner = 24.dp.toPx()
        if (corners) {
            for (signX in listOf(1, -1)) {
                for (signY in listOf(1, -1)) {
                    val start = Offset(if (signX > 0) x else size.width - x, if (signY > 0) y else size.height - y)
                    drawLine(Color(0xC0CFE9FF), start, start + Offset(signX * corner, 0f), stroke)
                    drawLine(Color(0xC0CFE9FF), start, start + Offset(0f, signY * corner), stroke)
                }
            }
        }
        if (book) {
            drawLine(
                Color(0xE0CFE9FF), Offset(size.width / 2f, y), Offset(size.width / 2f, size.height - y),
                strokeWidth = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())),
            )
        }
    }
}
