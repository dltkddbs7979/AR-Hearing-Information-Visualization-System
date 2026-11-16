package com.example.augmented_reality.presentation.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF071018)
val Panel = Color(0xFF12202B)
val PanelRaised = Color(0xFF1B3140)
val Foam = Color(0xFFF4F7FB)
val Muted = Color(0xFF9AABBA)
val Amber = Color(0xFFF0B429)
val Aqua = Color(0xFF7EE0D6)
val Coral = Color(0xFFFF8A80)

private val Colors = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF2A1D00),
    secondary = Aqua,
    onSecondary = Color(0xFF04211E),
    background = Ink,
    onBackground = Foam,
    surface = Panel,
    onSurface = Foam,
    surfaceVariant = PanelRaised,
    onSurfaceVariant = Muted,
    error = Coral,
)

@Composable
fun ArHearingTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Colors,
        content = content,
    )
}
