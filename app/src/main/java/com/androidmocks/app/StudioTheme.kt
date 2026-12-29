package com.androidmocks.app

import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

internal val StudioInk = Color(0xFFF2F5F9)
internal val StudioMuted = Color(0xFF96A0B0)
internal val StudioSurround = Color(0xFF0D0F12)
internal val StudioDock = Color(0xFF15181E)
internal val StudioChip = Color(0xFF1F242E)
internal val StudioStroke = Color(0xFF282E3B)
internal val StudioAccent = Color(0xFF5CE1C6)
internal val StudioAccentInk = Color(0xFF0A1416)

@Composable internal fun StudioTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(colorScheme=darkColorScheme(
        primary=StudioAccent,onPrimary=StudioAccentInk,primaryContainer=StudioChip,onPrimaryContainer=StudioInk,
        secondary=StudioMuted,secondaryContainer=StudioChip,onSecondaryContainer=StudioInk,
        background=StudioSurround,onBackground=StudioInk,surface=StudioDock,onSurface=StudioInk,
        surfaceVariant=StudioChip,onSurfaceVariant=StudioMuted,outline=StudioStroke,outlineVariant=StudioStroke),
        typography=base.copy(bodyLarge=base.bodyLarge.copy(fontFeatureSettings="tnum"),bodySmall=base.bodySmall.copy(fontFeatureSettings="tnum"),
            bodyMedium=base.bodyMedium.copy(fontFeatureSettings="tnum"),labelMedium=base.labelMedium.copy(fontFeatureSettings="tnum"),
            labelLarge=base.labelLarge.copy(fontFeatureSettings="tnum")),content=content)
}
