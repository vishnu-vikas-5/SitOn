package com.stillon.app.ui.theme

import androidx.compose.ui.graphics.Color

// Strict 4-color StillOn palette (matches Web & Desktop UI identically):
// 1. SageCanvas (#B7DABB): primary canvas, top/bottom bars, recessed pills
// 2. ButterSurface (#F8FCAC): cards, panels, dialogs, brand badge
// 3. BurgundyInk (#4A1414): ink/text, borders, offset shadows, primary CTAs
// 4. CoralAccent (#C94E4E): surgical accent only on plan changes/warnings/cancelled
val SageCanvas = Color(0xFFB7DABB)
val ButterSurface = Color(0xFFF8FCAC)
val BurgundyInk = Color(0xFF4A1414)
val CoralAccent = Color(0xFFC94E4E)

// Compatibility tokens mapped strictly to the 4-color palette across all screens
val BackgroundDark = SageCanvas
val SurfaceDark = SageCanvas
val SurfaceElevatedDark = ButterSurface
val SurfaceHighestDark = ButterSurface
val OutlineDark = BurgundyInk

val TextPrimaryDark = BurgundyInk
val TextSecondaryDark = Color(0xCC4A1414)

val AccentMint = BurgundyInk
val OnAccentMint = ButterSurface
val AccentMintContainer = SageCanvas
val OnAccentMintContainer = BurgundyInk

val ChangedAmber = CoralAccent
val ChangedAmberContainer = ButterSurface
val CancelledRed = CoralAccent
val CancelledRedContainer = ButterSurface
val ActiveGreen = BurgundyInk
val ActiveGreenContainer = SageCanvas
