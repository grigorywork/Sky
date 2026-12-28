package com.mss9ln.sky

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

@Composable
internal fun SkyAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    SkyAction(rememberVectorPainter(icon), label, enabled, destructive, onClick)
}

@Composable
internal fun SkyAction(
    icon: Painter,
    label: String,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val colors = if (destructive) {
        IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = palette.errorContainer,
            contentColor = palette.onErrorContainer,
        )
    } else {
        IconButtonDefaults.filledTonalIconButtonColors()
    }
    FilledTonalIconButton(
        onClick = onClick, enabled = enabled, colors = colors,
        modifier = Modifier.skyPress(interactions, enabled, pressedScale = .93f),
        interactionSource = interactions,
    ) {
        Icon(icon, label, Modifier.size(24.dp))
    }
}

@Composable
internal fun SkyButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    Button(
        onClick, modifier.skyPress(interactions, enabled), enabled,
        contentPadding = contentPadding, interactionSource = interactions, content = content,
    )
}

@Composable
internal fun SkyTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    FilledTonalButton(
        onClick, modifier.skyPress(interactions, enabled), enabled,
        contentPadding = contentPadding, interactionSource = interactions, content = content,
    )
}

@Composable
internal fun SkyTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    TextButton(onClick, modifier.skyPress(interactions, enabled), enabled, interactionSource = interactions, content = content)
}

@Composable
internal fun SkyMenu(expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    // Material owns popup opacity and dismissal. Offset just the content during entry.
    DropdownMenu(expanded, onDismissRequest, content = {
        val offset = remember { Animatable(1f) }
        LaunchedEffect(offset) { offset.animateTo(0f, skyTween(160)) }
        Column(
            Modifier.graphicsLayer { translationY = -6.dp.toPx() * offset.value },
            content = content,
        )
    })
}
