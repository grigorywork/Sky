package com.mss9ln.sky

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role

internal const val SCREEN_MOTION_MS = 190
internal const val PAGE_MOTION_MS = 165
internal const val PANEL_OPEN_MS = 195

internal fun <T> skyTween(duration: Int): TweenSpec<T> =
    tween(duration, easing = FastOutSlowInEasing)

internal fun skyOpenPanel(): EnterTransition =
    expandVertically(skyTween(PANEL_OPEN_MS), expandFrom = Alignment.Top) + fadeIn(skyTween(150))

internal fun skyClosePanel(): ExitTransition =
    shrinkVertically(skyTween(155), shrinkTowards = Alignment.Top) + fadeOut(skyTween(110))

@Composable
internal fun Modifier.skyClickable(
    enabled: Boolean = true,
    role: Role? = null,
    pressedScale: Float = .96f,
    onClick: () -> Unit,
): Modifier {
    val interactions = remember { MutableInteractionSource() }
    return skyPress(interactions, enabled, pressedScale)
        .clickable(interactions, LocalIndication.current, enabled, role = role, onClick = onClick)
}

@Composable
internal fun Modifier.skyPress(
    interactions: InteractionSource,
    enabled: Boolean,
    pressedScale: Float = .96f,
): Modifier {
    val pressed by interactions.collectIsPressedAsState()
    val down = enabled && pressed
    val size = animateFloatAsState(
        if (down) pressedScale else 1f,
        skyTween(if (down) 65 else 115),
        label = "Button press",
    )
    // Scale the artwork without shrinking the touch target or changing the layout.
    return drawWithContent {
        scale(size.value) { this@drawWithContent.drawContent() }
    }
}
