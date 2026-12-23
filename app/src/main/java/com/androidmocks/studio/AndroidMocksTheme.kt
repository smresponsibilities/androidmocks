package com.androidmocks.studio

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
fun AndroidMocksTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color(0xFFA7E9C4),
            secondary = Color(0xFF9CC7E8),
            background = Color(0xFF10141C),
            surface = Color(0xFF191F2A),
            onBackground = Color(0xFFE8EDF4),
            onSurface = Color(0xFFE8EDF4),
        ),
        content = content,
    )
}
