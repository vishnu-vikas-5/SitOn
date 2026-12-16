package com.stillon.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val StillOnColorScheme =
  lightColorScheme(
    primary = BurgundyInk,
    onPrimary = ButterSurface,
    primaryContainer = SageCanvas,
    onPrimaryContainer = BurgundyInk,
    secondary = BurgundyInk,
    onSecondary = ButterSurface,
    secondaryContainer = ButterSurface,
    onSecondaryContainer = BurgundyInk,
    tertiary = CoralAccent,
    onTertiary = ButterSurface,
    tertiaryContainer = ButterSurface,
    onTertiaryContainer = CoralAccent,
    background = SageCanvas,
    onBackground = BurgundyInk,
    surface = SageCanvas,
    onSurface = BurgundyInk,
    surfaceVariant = ButterSurface,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = SageCanvas,
    surfaceContainerLow = SageCanvas,
    surfaceContainer = ButterSurface,
    surfaceContainerHigh = ButterSurface,
    surfaceContainerHighest = ButterSurface,
    outline = BurgundyInk,
    outlineVariant = BurgundyInk,
    error = CoralAccent,
    onError = ButterSurface,
    errorContainer = ButterSurface,
    onErrorContainer = CoralAccent,
  )

@Composable
fun StillOnTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = StillOnColorScheme,
    typography = Typography,
    content = content,
  )
}
