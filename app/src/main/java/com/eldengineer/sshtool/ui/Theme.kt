package com.eldengineer.sshtool.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Accent = Color(0xFF7CE3B0)

private val colors = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF1F4D38),
    onPrimaryContainer = Color(0xFFB8F5D5),
    secondary = Color(0xFF9CC9F5),
    background = Color(0xFF101214),
    surface = Color(0xFF15181B),
    surfaceVariant = Color(0xFF22272C),
    surfaceContainer = Color(0xFF1A1E22),
    surfaceContainerHigh = Color(0xFF20252A),
    surfaceContainerHighest = Color(0xFF272D33),
    surfaceContainerLow = Color(0xFF16191C),
    onSurface = Color(0xFFE8ECEF),
    onSurfaceVariant = Color(0xFFA9B2BA),
    outline = Color(0xFF59636C),
    outlineVariant = Color(0xFF353C43),
    error = Color(0xFFFF8A80),
)

@Composable
fun SshToolTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, content = content)
}
