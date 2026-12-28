package com.mss9ln.sky

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val REVIEW_LENGTH_MS = 2_000L
private const val REVIEW_ENTER_MS = 180
private const val REVIEW_EXIT_MS = 175

@Composable
internal fun CaptureReviewOverlay(review: CaptureReview, onFinished: (String) -> Unit) {
    val bitmap = review.image
    val finish by rememberUpdatedState(onFinished)
    val reveal = remember(review.pageId) { Animatable(0f) }
    LaunchedEffect(review.pageId, bitmap) {
        if (bitmap != null) {
            val scale = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f).coerceIn(0f, 1f)
            if (scale == 0f) {
                reveal.snapTo(1f)
                delay(REVIEW_LENGTH_MS)
            } else {
                val motion = object : MotionDurationScale {
                    override val scaleFactor = scale
                }
                withContext(motion) {
                    // Keep the shutter wait fixed even if the device draws the first frame late.
                    withTimeoutOrNull(REVIEW_LENGTH_MS) {
                        val enter = launch { reveal.animateTo(1f, skyTween(REVIEW_ENTER_MS)) }
                        delay(REVIEW_LENGTH_MS - (REVIEW_EXIT_MS * scale).toLong())
                        enter.cancelAndJoin()
                        reveal.animateTo(0f, skyTween(REVIEW_EXIT_MS))
                        awaitCancellation()
                    }
                }
            }
        }
        finish(review.pageId)
    }

    if (bitmap == null) return
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val blurred by produceState(false, bitmap) {
        value = withContext(Dispatchers.Default) { PageImages.mayBeBlurred(bitmap) }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value }.background(Color.Black)) {
        Image(
            image, "Снимок",
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = 1f - .025f * (1f - reveal.value)
                scaleY = scaleX
            },
            contentScale = ContentScale.Fit,
        )
        if (blurred) {
            Text(
                "Возможен смаз",
                Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 58.dp)
                    .background(Color(0xE6223443), MaterialTheme.shapes.large)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}
