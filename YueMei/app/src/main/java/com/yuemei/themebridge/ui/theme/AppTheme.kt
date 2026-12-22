package com.yuemei.themebridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF1F5C4D),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB6ECDB),
    onPrimaryContainer = Color(0xFF00251C),
    secondary = Color(0xFF7A5B16),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE2A8),
    onSecondaryContainer = Color(0xFF271900),
    tertiary = Color(0xFF3D6373),
    background = Color(0xFFF7FAF6),
    onBackground = Color(0xFF191C1A),
    surface = Color(0xFFF7FAF6),
    onSurface = Color(0xFF191C1A),
    surfaceVariant = Color(0xFFDCE5DF),
    onSurfaceVariant = Color(0xFF404944),
    outline = Color(0xFF707973),
    outlineVariant = Color(0xFFC0C9C3),
    surfaceContainer = Color(0xFFEBEFEA),
    surfaceContainerHigh = Color(0xFFE5E9E4),
    surfaceContainerLow = Color(0xFFF1F5F0),
    error = Color(0xFFBA1A1A),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9BD0BF),
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF005141),
    onPrimaryContainer = Color(0xFFB6ECDB),
    secondary = Color(0xFFEBC36E),
    onSecondary = Color(0xFF412D00),
    secondaryContainer = Color(0xFF5D4309),
    onSecondaryContainer = Color(0xFFFFE2A8),
    tertiary = Color(0xFFA5CCDF),
    background = Color(0xFF101412),
    onBackground = Color(0xFFE0E3DF),
    surface = Color(0xFF101412),
    onSurface = Color(0xFFE0E3DF),
    surfaceVariant = Color(0xFF404944),
    onSurfaceVariant = Color(0xFFC0C9C3),
    outline = Color(0xFF8A938D),
    outlineVariant = Color(0xFF404944),
    surfaceContainer = Color(0xFF1C201E),
    surfaceContainerHigh = Color(0xFF262B28),
    surfaceContainerLow = Color(0xFF181C1A),
    error = Color(0xFFFFB4AB),
)

@Composable
fun YueMeiTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content,
    )
}
