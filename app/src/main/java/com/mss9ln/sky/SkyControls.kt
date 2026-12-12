package com.mss9ln.sky

import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp

@Composable
internal fun SkyAction(icon: ImageVector, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    SkyAction(rememberVectorPainter(icon), label, enabled, onClick)
}

@Composable
internal fun SkyAction(icon: Painter, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
        Icon(icon, label, Modifier.size(24.dp))
    }
}
