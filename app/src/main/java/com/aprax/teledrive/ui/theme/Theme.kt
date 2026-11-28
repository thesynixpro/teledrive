package com.aprax.teledrive.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DriveColors = darkColorScheme(
    primary = Color(0xFF8AB4F8),
    onPrimary = Color(0xFF082044),
    secondary = Color(0xFFB8C7E5),
    background = Color(0xFF0D1118),
    surface = Color(0xFF151C27),
    surfaceVariant = Color(0xFF202A38),
    onBackground = Color(0xFFE8EEF8),
    onSurface = Color(0xFFE8EEF8),
    onSurfaceVariant = Color(0xFFB4C0D2)
)

@Composable
fun TeleDriveTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DriveColors, content = content)
}
