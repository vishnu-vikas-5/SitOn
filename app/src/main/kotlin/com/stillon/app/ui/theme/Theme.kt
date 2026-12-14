package com.stillon.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val StillOnDarkColorScheme =
  darkColorScheme(
    primary = AccentMint,
    onPrimary = OnAccentMint,
    primaryContainer = AccentMintContainer,
    onPrimaryContainer = OnAccentMintContainer,
    secondary = AccentMint,
    onSecondary = OnAccentMint,
    secondaryContainer = SurfaceElevatedDark,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = ChangedAmber,
    onTertiary = BackgroundDark,
    tertiaryContainer = ChangedAmberContainer,
    onTertiaryContainer = ChangedAmber,
    background = BackgroundDark,
    onBackground = TextPrimaryDark,
    surface = SurfaceDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = SurfaceElevatedDark,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = BackgroundDark,
    surfaceContainerLow = SurfaceDark,
    surfaceContainer = SurfaceElevatedDark,
    surfaceContainerHigh = SurfaceHighestDark,
    outline = OutlineDark,
    outlineVariant = OutlineDark,
    error = CancelledRed,
    onError = BackgroundDark,
    errorContainer = CancelledRedContainer,
    onErrorContainer = CancelledRed,
  )

@Composable
fun StillOnTheme(content: @Composable () -> Unit) {
  MaterialTheme(
    colorScheme = StillOnDarkColorScheme,
    typography = Typography,
    content = content,
  )
}
