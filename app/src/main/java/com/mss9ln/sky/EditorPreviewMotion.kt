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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class DisplayedPage(val frame: PreviewFrame, val transform: Modifier) {
    val id get() = frame.pageId
}

private const val START_COVER = 254f / 255f

internal fun pageBlendDuration(cover: Float, returning: Boolean): Int {
    val remaining = if (returning) 1f - cover else cover / START_COVER
    return (PAGE_MOTION_MS * remaining).roundToInt().coerceIn(1, PAGE_MOTION_MS)
}

@Composable
internal fun EditorPreviewMotion(
    result: Result<PreviewFrame>?,
    imageTransform: Modifier,
    onImageSize: (IntSize) -> Unit,
) {
    val frame = result?.getOrNull()
    val ready = remember(frame, imageTransform) { frame?.let { DisplayedPage(it, imageTransform) } }
    var settled by remember { mutableStateOf<DisplayedPage?>(null) }
    var blending by remember { mutableStateOf<DisplayedPage?>(null) }
    // Keep an already visible blend intact. Requests made during it are never queued.
    val active = blending?.takeIf { it.id != ready?.id } ?: ready ?: settled
    if (ready != null) {
        SideEffect {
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
            delay(240)
            showLoading = true
        }
    }
    val dim = animateFloatAsState(
        if (failed) .56f else 1f,
        skyTween(110), label = "Pending page",
    )

    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = dim.value }.background(backdrop),
        contentAlignment = Alignment.Center,
    ) {
        if (active != null) {
            val previous = settled
            val switching = previous?.id != active.id
            val drawn = remember(active.id) { CompletableDeferred<Unit>() }
            val image = Modifier.fillMaxSize().then(active.transform)
            val target = if (!switching) image else image.drawWithContent {
                drawContent()
                if (!drawn.isCompleted) drawn.complete(Unit)
            }
            DrawPreviewFrame(active.frame, target)
            if (switching) {
                // Render the incoming bitmap at full opacity under the old page. Leave one
                // alpha step uncovered so the renderer cannot discard it as fully occluded.
                val cover = remember(active.id) { Animatable(START_COVER) }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = cover.value }.background(backdrop)) {
                    if (previous != null) DrawPreviewFrame(previous.frame, Modifier.fillMaxSize().then(previous.transform))
                }
                val current by rememberUpdatedState(active)
                SideEffect { if (blending != null) blending = active }
                val returning = previous != null && ready?.id == previous.id
                LaunchedEffect(active.id, returning) {
                    // Decoding and composing a new page can take longer than the entire tween.
                    drawn.await()
                    blending = current
                    // A quick tap back to the previous sheet retraces the current mix,
                    // instead of completing two full-length transitions in succession.
                    val duration = pageBlendDuration(cover.value, returning)
                    cover.animateTo(if (returning) 1f else 0f, skyTween(duration))
                    settled = if (returning) previous else current
                    blending = null
                }
            } else {
                SideEffect { settled = active }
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
