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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay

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

    LaunchedEffect(frame?.pageId) {
        outgoing = null
        if (ready == null) return@LaunchedEffect
        val previous = shown
        if (previous?.frame?.pageId == ready.frame.pageId) {
            reveal.snapTo(1f)
            return@LaunchedEffect
        }
        reveal.snapTo(0f)
        // Keep only the last ready frame. The old page's decoder and gestures have already been cancelled.
        outgoing = previous
        shown = ready
        reveal.animateTo(1f, skyTween(PAGE_MOTION_MS))
        outgoing = null
    }

    if (ready != null) {
        SideEffect {
            if (shown?.frame?.pageId == ready.frame.pageId) shown = ready
            onImageSize(IntSize(ready.frame.image.width, ready.frame.image.height))
        }
    }

    val active = ready?.takeIf { it.frame.pageId == shown?.frame?.pageId }
    val waiting = active == null
    val old = if (waiting) shown else outgoing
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
        if (waiting && (loading && showLoading || failed)) .56f else 1f,
        skyTween(110), label = "Pending page",
    )

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (old != null) {
            DrawPreviewFrame(old.frame, Modifier.fillMaxSize().graphicsLayer { alpha = dim.value }.then(old.transform))
        }
        if (active != null) {
            // Fade in the whole viewport so pages with different aspect ratios blend without flashing.
            Box(Modifier.fillMaxSize().graphicsLayer {
                alpha = reveal.value
                compositingStrategy = CompositingStrategy.ModulateAlpha
            }.background(backdrop)) {
                DrawPreviewFrame(active.frame, Modifier.fillMaxSize().then(active.transform))
            }
        } else if (failed || loading && showLoading) {
            Surface(shape = MaterialTheme.shapes.small) {
                Text(if (failed) "Страница не открылась" else "Открываю страницу…")
            }
        }
    }
}
