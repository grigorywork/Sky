package com.mss9ln.sky

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val ThumbnailWidth = 64.dp
internal val EditorPageStripHeight = 76.dp
private val ThumbnailSpacing = 5.dp

@Composable
internal fun EditorPageStrip(model: SkyViewModel, enabled: Boolean, index: Int) {
    val strip = rememberLazyListState()
    val thumbnailEdge = with(LocalDensity.current) { (EditorPageStripHeight - 6.dp).toPx() * 1.2f }
        .roundToInt().coerceIn(160, 400)
    LaunchedEffect(index) {
        if (index >= 0 && strip.layoutInfo.visibleItemsInfo.none { it.index == index }) {
            strip.animateScrollToItem(index)
        }
    }
    LazyRow(
        Modifier.fillMaxWidth(),
        state = strip,
        horizontalArrangement = Arrangement.spacedBy(ThumbnailSpacing),
    ) {
        itemsIndexed(model.pages, key = { _, page -> page.id }) { position, page ->
            val selected = model.selection == page.id
            val move by rememberUpdatedState<(Int) -> Unit>({ model.move(page.id, it) })
            val currentPosition by rememberUpdatedState(position)
            val lastIndex by rememberUpdatedState(model.pages.lastIndex)
            val scope = rememberCoroutineScope()
            var offset by remember(page.id) { mutableFloatStateOf(0f) }
            val lifted by remember(page.id) { derivedStateOf { offset != 0f } }
            var settling by remember(page.id) { mutableStateOf(false) }
            var settleJob by remember(page.id) { mutableStateOf<Job?>(null) }
            fun settle() {
                settleJob?.cancel()
                settleJob = scope.launch {
                    animate(offset, 0f, animationSpec = skyTween(185)) { value, _ -> offset = value }
                    settling = false
                }
            }
            val frame = RoundedCornerShape(10.dp)
            val outline by animateColorAsState(
                if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                skyTween(PAGE_MOTION_MS), label = "Selected page",
            )
            Box(
                Modifier.animateItem(
                    fadeInSpec = skyTween(150),
                    placementSpec = if (settling) null else skyTween(PAGE_MOTION_MS),
                    fadeOutSpec = skyTween(125),
                )
                    .size(ThumbnailWidth, EditorPageStripHeight).zIndex(if (lifted) 1f else 0f)
                    .graphicsLayer { translationX = offset }.clip(frame)
                    .skyClickable { model.select(page.id) }
                    .background(MaterialTheme.colorScheme.surfaceVariant).border(1.5.dp, outline, frame)
                    .semantics { contentDescription = "Страница " + (position + 1); this.selected = selected }
                    .pointerInput(page.id, enabled) {
                        if (enabled) {
                            val step = (ThumbnailWidth + ThumbnailSpacing).toPx()
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    settleJob?.cancel()
                                    settling = false
                                    model.select(page.id)
                                },
                                onDragEnd = {
                                    val draggedPages = (offset / step).roundToInt()
                                    val movement = draggedPages.coerceIn(-currentPosition, (lastIndex - currentPosition).coerceAtLeast(0))
                                    settling = true
                                    offset -= movement * step
                                    move(movement)
                                    settle()
                                },
                                onDragCancel = { settle() },
                            ) { change, distance ->
                                change.consume()
                                offset += distance.x
                            }
                        }
                    },
            ) {
                PreviewImage(
                    model.source(page), page, thumbnailEdge,
                    Modifier.fillMaxSize().padding(3.dp), role = PreviewRole.THUMBNAIL,
                )
                Text(
                    (position + 1).toString(),
                    Modifier.align(Alignment.BottomEnd).clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surface).padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}
