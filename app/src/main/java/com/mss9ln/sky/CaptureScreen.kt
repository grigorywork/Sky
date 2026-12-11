package com.mss9ln.sky

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CaptureScreen(
    model: SkyViewModel,
    lensSheet: Boolean,
    onLensSheet: (Boolean) -> Unit,
    onOpen: () -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    fun hasPermission() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
        PackageManager.PERMISSION_GRANTED

    var allowed by remember { mutableStateOf(hasPermission()) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) allowed = hasPermission()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val lenses by produceState<List<Lens>?>(null, allowed) {
        value = if (allowed) withContext(Dispatchers.IO) {
            runCatching { CameraCatalog.read(context) }.getOrDefault(emptyList())
        } else null
    }
    val available = lenses.orEmpty()
    val main = available.firstOrNull { !it.isFront } ?: available.firstOrNull()
    val chosen = available.find { it.id == model.preferences.lens } ?: main
    var ready by remember(chosen?.id) { mutableStateOf(false) }
    var error by remember(chosen?.id) { mutableStateOf<String?>(null) }
    var preview by remember(chosen?.id) { mutableStateOf<CameraPreview?>(null) }

    Box(Modifier.fillMaxSize().background(Color(0xFF142231))) {
        if (allowed && chosen != null) {
            key(chosen.id) {
                LivePreview(
                    chosen,
                    onView = { preview = it },
                    onReady = {
                        ready = it
                        if (it) error = null
                    },
                    onError = { error = it },
                    onPhoto = model::captured,
                )
            }
        }
        if (allowed && ready && model.preferences.guides) CaptureGuides()

        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xA0000000), Color.Transparent)))
                .safeDrawingPadding().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (model.cameraBack) {
                SkyAction(Icons.Filled.Close, "К страницам", onClick = model::backFromCamera)
            } else {
                Text("Sky", color = Color.White, style = MaterialTheme.typography.titleLarge)
            }
            SkyAction(Icons.Filled.Settings, "Настройки", onClick = { model.show(SkyScreen.SETTINGS) })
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
                    Text(requireNotNull(error), color = Color.White)
                    if (main != null && chosen?.id != main.id) {
                        Button(onClick = { model.preferences.chooseLens(main.id) }) { Text("Основная") }
                    }
                }
                lenses != null && available.isEmpty() -> Text("Камера недоступна", color = Color.White)
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xB8000000))))
                .safeDrawingPadding().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (chosen != null) {
                FilledTonalButton(onClick = { onLensSheet(true) }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(chosen.title, Modifier.padding(end = 4.dp))
                    Icon(Icons.Filled.KeyboardArrowDown, "Выбор камеры")
                }
            }
            Box(Modifier.fillMaxWidth().heightIn(min = 66.dp)) {
                FilledTonalButton(
                    onClick = onOpen, enabled = !model.busy,
                    modifier = Modifier.align(Alignment.CenterStart).heightIn(min = 48.dp),
                ) {
                    Text("Открыть")
                }
                Box(Modifier.align(Alignment.Center)) {
                    Shutter(ready && !model.busy) { preview?.capture() }
                }
                FilledTonalButton(
                    onClick = { model.show(SkyScreen.EDITOR) },
                    modifier = Modifier.align(Alignment.CenterEnd).heightIn(min = 48.dp)
                        .semantics { contentDescription = "Страницы" },
                ) { Text(model.pages.size.toString()) }
            }
        }
    }

    if (lensSheet && chosen != null) {
        ModalBottomSheet(onDismissRequest = { onLensSheet(false) }) {
            Text("Камера", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleMedium)
            available.forEach { option ->
                val selected = option.id == chosen.id
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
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

@Composable
private fun LivePreview(
    lens: Lens,
    onView: (CameraPreview) -> Unit,
    onReady: (Boolean) -> Unit,
    onError: (String) -> Unit,
    onPhoto: (java.io.File) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val ready by rememberUpdatedState(onReady)
    val error by rememberUpdatedState(onError)
    val photo by rememberUpdatedState(onPhoto)
    val view = remember(context, lens.id) {
        CameraPreview(context, lens, { ready(it) }, { error(it) }, { photo(it) })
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
private fun Shutter(enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(66.dp).clip(CircleShape).background(if (enabled) Color.White else Color(0x99FFFFFF))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Снять страницу" },
    )
}

@Composable
private fun CaptureGuides() {
    Canvas(Modifier.fillMaxSize()) {
        val x = size.width * 0.12f
        val y = size.height * 0.24f
        val stroke = 2.dp.toPx()
        val corner = 24.dp.toPx()
        for (signX in listOf(1, -1)) {
            for (signY in listOf(1, -1)) {
                val start = Offset(if (signX > 0) x else size.width - x, if (signY > 0) y else size.height - y)
                drawLine(Color(0xC0CFE9FF), start, start + Offset(signX * corner, 0f), stroke)
                drawLine(Color(0xC0CFE9FF), start, start + Offset(0f, signY * corner), stroke)
            }
        }
    }
}
