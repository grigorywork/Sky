package com.mss9ln.sky

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter

internal const val SCREEN_MOTION_MS = 220
internal const val PAGE_MOTION_MS = 185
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
    return skyPress(interactions, pressedScale)
        .clickable(interactions, LocalIndication.current, enabled, role = role, onClick = onClick)
}

@Composable
internal fun Modifier.skyPress(
    interactions: InteractionSource,
    pressedScale: Float = .96f,
): Modifier {
    // Keep consuming Release/Cancel when an action temporarily disables its button.
    val size = remember(interactions) { Animatable(1f) }
    LaunchedEffect(interactions, pressedScale) {
        interactions.interactions.filter {
            it is PressInteraction.Press || it is PressInteraction.Release || it is PressInteraction.Cancel
        }.collectLatest { event ->
            when (event) {
                is PressInteraction.Press -> size.animateTo(pressedScale, skyTween(65))
                is PressInteraction.Release -> {
                    // A scrollable parent can deliver Press and Release within the same frame.
                    if (size.value > (1f + pressedScale) / 2f) size.animateTo(pressedScale, skyTween(45))
                    size.animateTo(1f, skyTween(125))
                }
                is PressInteraction.Cancel -> size.animateTo(1f, skyTween(85))
            }
        }
    }
    // Scale the artwork without shrinking the touch target or changing the layout.
    return drawWithContent {
        val factor = size.value
        if (factor == 1f) drawContent() else scale(factor) { this@drawWithContent.drawContent() }
    }
}
