package com.mss9ln.sky

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EditorPagePreview(file: File, page: Page, editorEdge: Int, modifier: Modifier) {
    var zoom by remember(page.id) { mutableFloatStateOf(1f) }
    var offset by remember(page.id) { mutableStateOf(Offset.Zero) }
    var original by remember(page.id) { mutableStateOf(false) }
    val imageTransform = remember(page.id) {
        Modifier.graphicsLayer {
            scaleX = zoom
            scaleY = zoom
            translationX = offset.x
            translationY = offset.y
        }
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var imageSize by remember(file, page.id) { mutableStateOf(IntSize.Zero) }
    val baseEdge = ((editorEdge + 127) / 128 * 128).coerceIn(768, 2_800)
    var renderEdge by remember(page.id, file, baseEdge) { mutableIntStateOf(baseEdge) }
    val rasters = remember { EditorRasterCache() }
    val zoomStep by remember(page.id) {
        derivedStateOf {
            when {
                zoom >= 2.6f -> 3
                zoom >= 1.55f -> 2
                else -> 1
            }
        }
    }
    val requestedEdge = (baseEdge * zoomStep).coerceAtMost(2_800)
    // The tools panel changes the visible height on each frame. Render against the
    // editor's stable bounds and keep gesture bounds independent of raster requests.
    LaunchedEffect(requestedEdge) {
        if (requestedEdge > renderEdge) {
            delay(100)
            renderEdge = requestedEdge
        }
    }
    val gestures = rememberTransformableState { zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(1f, 4f)
        offset = limitPan(offset + panChange, zoom, viewport, imageSize)
    }
    Box(
        modifier.clipToBounds()
            .onSizeChanged { size ->
                viewport = size
                // The tools panel resizes this viewport on every animation frame.
                if (offset != Offset.Zero) offset = limitPan(offset, zoom, size, imageSize)
            }
            .semantics {
                contentDescription = "Предпросмотр страницы"
                stateDescription = "${(zoom * 100).roundToInt()}%"
                customActions = listOf(
                    CustomAccessibilityAction(if (zoom == 1f) "Увеличить" else "Вернуть масштаб") {
                        zoom = if (zoom == 1f) 2f else 1f
                        offset = Offset.Zero
                        true
                    },
                    CustomAccessibilityAction(if (original) "Показать обработку" else "Сравнить с оригиналом") {
                        original = !original
                        true
                    },
                )
            }
            .transformable(gestures, canPan = { zoom > 1f }, lockRotationOnZoomPan = true)
            .pointerInput(page.id) {
                awaitEachGesture {
                    val pressed = awaitFirstDown(requireUnconsumed = false)
                    if (awaitLongPressOrCancellation(pressed.id) != null) {
                        original = true
                        try {
                            waitForUpOrCancellation()
                        } finally {
                            original = false
                        }
                    }
                }
            },
    ) {
        val beforeCleanup = if (original && page.spots.isNotEmpty()) {
            val result by pageBitmap(
                file, page.copy(spots = emptyList(), marks = emptyList()), renderEdge, rasters = rasters,
            )
            result?.getOrNull()
        } else null
        val comparing = original && (page.spots.isEmpty() || beforeCleanup != null)
        EditorPreviewMotion(
            previewFrame(file, page, renderEdge, original = comparing, beforeCleanup = beforeCleanup, rasters = rasters),
            imageTransform,
            onImageSize = { size ->
                if (size != imageSize) {
                    imageSize = size
                    if (offset != Offset.Zero) offset = limitPan(offset, zoom, viewport, size)
                }
            },
        )
        if (comparing && imageSize != IntSize.Zero) {
            Text(
                "До обработки",
                Modifier.align(Alignment.TopCenter)
                    .background(MaterialTheme.colorScheme.surface, MaterialTheme.shapes.small)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

private fun limitPan(offset: Offset, zoom: Float, viewport: IntSize, image: IntSize): Offset {
    if (image.width <= 0 || image.height <= 0) return Offset.Zero
    val scale = zoom * minOf(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
    val overflowX = maxOf(0f, (image.width * scale - viewport.width) / 2f)
    val overflowY = maxOf(0f, (image.height * scale - viewport.height) / 2f)
    return Offset(offset.x.coerceIn(-overflowX, overflowX), offset.y.coerceIn(-overflowY, overflowY))
}
