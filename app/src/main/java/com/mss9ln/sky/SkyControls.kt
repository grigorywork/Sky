package com.mss9ln.sky

import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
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
    val colors = if (destructive) {
        IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = palette.errorContainer,
            contentColor = palette.onErrorContainer,
        )
    } else {
        IconButtonDefaults.filledTonalIconButtonColors()
    }
    FilledTonalIconButton(onClick = onClick, enabled = enabled, colors = colors) {
        Icon(icon, label, Modifier.size(24.dp))
    }
}
