package com.refind.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val ObsidianBg = Color(0xFF09090B)
val ObsidianSurface = Color(0xFF131317)
val ObsidianElevated = Color(0xFF1B1B21)
val SkyAccent = Color(0xFF38BDF8)
val EmeraldTrust = Color(0xFF10B981)
val WarmAmber = Color(0xFFF59E0B)

private val DarkPalette = darkColorScheme(
    primary = SkyAccent,
    onPrimary = Color(0xFF05202E),
    secondary = EmeraldTrust,
    onSecondary = Color(0xFF042218),
    tertiary = WarmAmber,
    background = ObsidianBg,
    onBackground = Color(0xFFF4F4F5),
    surface = ObsidianSurface,
    onSurface = Color(0xFFF4F4F5),
    surfaceVariant = ObsidianElevated,
    onSurfaceVariant = Color(0xFFA1A1AA),
    outline = Color(0xFF27272A)
)

private val LightPalette = lightColorScheme(
    primary = Color(0xFF0284C7),
    onPrimary = Color.White,
    secondary = Color(0xFF059669),
    onSecondary = Color.White,
    tertiary = Color(0xFFD97706),
    background = Color(0xFFFAFAFA),
    onBackground = Color(0xFF09090B),
    surface = Color.White,
    onSurface = Color(0xFF09090B),
    surfaceVariant = Color(0xFFF1F5F9),
    onSurfaceVariant = Color(0xFF52525B),
    outline = Color(0xFFE4E4E7)
)

@Composable
fun RefindTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkPalette else LightPalette
    MaterialTheme(
        colorScheme = colors,
        content = content
    )
}
