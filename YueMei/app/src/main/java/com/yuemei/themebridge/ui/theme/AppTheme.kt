package com.yuemei.themebridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * 应用配色：中性浅灰底 + 纯白卡片 + 墨绿强调色。
 * 卡片统一用 surfaceContainerLow（浅色为白、深色为抬升一档的深灰），
 * 背景用 background，分区底色用 surfaceContainer。
 */
private val LightColors = lightColorScheme(
    primary = Color(0xFF1F6B57),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD3EEE4),
    onPrimaryContainer = Color(0xFF06301F),
    secondary = Color(0xFF5C6B64),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEBE3),
    onSecondaryContainer = Color(0xFF18211D),
    tertiary = Color(0xFF3D6373),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFD3E7F2),
    onTertiaryContainer = Color(0xFF10222C),
    background = Color(0xFFF3F5F4),
    onBackground = Color(0xFF151A18),
    surface = Color(0xFFF3F5F4),
    onSurface = Color(0xFF151A18),
    surfaceVariant = Color(0xFFE7ECE9),
    onSurfaceVariant = Color(0xFF5B6762),
    outline = Color(0xFF8B9691),
    outlineVariant = Color(0xFFDDE4E0),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFECF0EE),
    surfaceContainerHigh = Color(0xFFE5EAE7),
    surfaceContainerHighest = Color(0xFFDDE4E0),
    error = Color(0xFFC0392B),
    onError = Color.White,
    errorContainer = Color(0xFFFADCD8),
    onErrorContainer = Color(0xFF5C1A12),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FD6BF),
    onPrimary = Color(0xFF07331F),
    primaryContainer = Color(0xFF1E4A3D),
    onPrimaryContainer = Color(0xFFC4EEE0),
    secondary = Color(0xFFB4C5BC),
    onSecondary = Color(0xFF1E2A25),
    secondaryContainer = Color(0xFF2C3B35),
    onSecondaryContainer = Color(0xFFD6E6DD),
    tertiary = Color(0xFFA5CCDF),
    onTertiary = Color(0xFF10222C),
    tertiaryContainer = Color(0xFF27414F),
    onTertiaryContainer = Color(0xFFD3E7F2),
    background = Color(0xFF0E1211),
    onBackground = Color(0xFFE2E8E4),
    surface = Color(0xFF0E1211),
    onSurface = Color(0xFFE2E8E4),
    surfaceVariant = Color(0xFF27302C),
    onSurfaceVariant = Color(0xFFA9B5AF),
    outline = Color(0xFF7F8B85),
    outlineVariant = Color(0xFF2F3935),
    surfaceContainerLowest = Color(0xFF1A211E),
    surfaceContainerLow = Color(0xFF161C1A),
    surfaceContainer = Color(0xFF1D2421),
    surfaceContainerHigh = Color(0xFF232B28),
    surfaceContainerHighest = Color(0xFF2A332F),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF5C1A12),
    onErrorContainer = Color(0xFFFADCD8),
)

@Composable
fun YueMeiTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (dark) DarkColors else LightColors,
        content = content,
    )
}
