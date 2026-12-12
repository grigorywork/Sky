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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun EditorPagePreview(file: File, page: Page, modifier: Modifier) {
    var zoom by remember(page.id) { mutableFloatStateOf(1f) }
    var offset by remember(page.id) { mutableStateOf(Offset.Zero) }
    var original by remember(page.id) { mutableStateOf(false) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val gestures = rememberTransformableState { zoomChange, panChange, _ ->
        zoom = (zoom * zoomChange).coerceIn(1f, 4f)
        val overflowX = viewport.width * (zoom - 1f) / 2f
        val overflowY = viewport.height * (zoom - 1f) / 2f
        offset = Offset(
            (offset.x + panChange.x).coerceIn(-overflowX, overflowX),
            (offset.y + panChange.y).coerceIn(-overflowY, overflowY),
        )
    }
    Box(
        modifier.clipToBounds().onSizeChanged { viewport = it }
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
        val shown = if (original) {
            page.copy(filter = PageFilter.ORIGINAL, tones = ToneAdjustments.Neutral, spots = emptyList(), marks = emptyList())
        } else page
        PreviewImage(file, shown, 960, Modifier.fillMaxSize().graphicsLayer {
            scaleX = zoom
            scaleY = zoom
            translationX = offset.x
            translationY = offset.y
        })
        if (original) {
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
