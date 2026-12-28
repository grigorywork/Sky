package com.mss9ln.sky

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull

private data class DisplayedPage(val frame: PreviewFrame, val transform: Modifier)

@Composable
internal fun EditorPreviewMotion(
    result: Result<PreviewFrame>?,
    imageTransform: Modifier,
    onImageSize: (IntSize) -> Unit,
) {
    val frame = result?.getOrNull()
    val ready = remember(frame, imageTransform) { frame?.let { DisplayedPage(it, imageTransform) } }
    var shown by remember { mutableStateOf<DisplayedPage?>(null) }
    var outgoing by remember { mutableStateOf<DisplayedPage?>(null) }
    val reveal = remember { Animatable(1f) }

    val latest by rememberUpdatedState(ready)
    LaunchedEffect(Unit) {
        // Finish a blend even if the next decode is pending. Skip superseded requests,
        // never queue images or keep a third displayed frame.
        snapshotFlow { latest?.frame?.pageId }.filterNotNull().conflate().collect { id ->
            val target = latest?.takeIf { it.frame.pageId == id } ?: return@collect
            if (shown?.frame?.pageId == id) return@collect
            reveal.snapTo(0f)
            outgoing = shown
            shown = target
            reveal.animateTo(1f, skyTween(PAGE_MOTION_MS))
            outgoing = null
        }
    }

    if (ready != null) {
        SideEffect {
            if (shown?.frame?.pageId == ready.frame.pageId) shown = ready
            onImageSize(IntSize(ready.frame.image.width, ready.frame.image.height))
        }
    }

    val loading = result == null
    val failed = result?.isFailure == true
    val backdrop = MaterialTheme.colorScheme.surface
    var showLoading by remember { mutableStateOf(false) }
    LaunchedEffect(loading) {
        showLoading = false
        if (loading) {
            delay(140)
            showLoading = true
        }
    }
    val dim = animateFloatAsState(
        if (loading && showLoading || failed) .56f else 1f,
        skyTween(110), label = "Pending page",
    )

    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = dim.value },
        contentAlignment = Alignment.Center,
    ) {
        outgoing?.let { old ->
            DrawPreviewFrame(old.frame, Modifier.fillMaxSize().then(old.transform))
        }
        shown?.let { active ->
            // Composite the background and page as a unit, including narrow or rotated pages.
            Box(Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value }.background(backdrop)) {
                DrawPreviewFrame(active.frame, Modifier.fillMaxSize().then(active.transform))
            }
        }
    }
    if (failed || loading && showLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Surface(shape = MaterialTheme.shapes.small) {
                Text(if (failed) "Страница не открылась" else "Открываю страницу…")
            }
        }
    }
}
