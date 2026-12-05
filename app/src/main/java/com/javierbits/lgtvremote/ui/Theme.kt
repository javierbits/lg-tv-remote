package com.javierbits.lgtvremote.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val RemoteScheme = darkColorScheme(
    primary = Color(0xFFE5484D),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3B1316),
    onPrimaryContainer = Color(0xFFFFDADB),
    secondary = Color(0xFF9BA0A8),
    onSecondary = Color(0xFF0B0B0D),
    secondaryContainer = Color(0xFF23232A),
    onSecondaryContainer = Color(0xFFE7E7EA),
    background = Color(0xFF0B0B0D),
    onBackground = Color(0xFFF3F3F5),
    surface = Color(0xFF141418),
    onSurface = Color(0xFFF3F3F5),
    surfaceVariant = Color(0xFF1D1D22),
    onSurfaceVariant = Color(0xFFA2A6AE),
    outline = Color(0xFF303036),
    outlineVariant = Color(0xFF232329),
    error = Color(0xFFE5484D),
    onError = Color(0xFFFFFFFF),
)

val StatusGreen = Color(0xFF3DD68C)
val StatusAmber = Color(0xFFF5A524)

@Composable
fun LgRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = RemoteScheme, content = content)
}
