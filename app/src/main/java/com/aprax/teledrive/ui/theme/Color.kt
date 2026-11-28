package com.aprax.teledrive.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * TeleDrive - Aprax light palette.
 *
 * The app is intentionally Light-only: a clean white surface hierarchy with a
 * calm blue accent. These tokens feed the Material 3 [lightColorScheme] in
 * [Theme.kt]. Do not add dark values here — the app must never fall back to a
 * dark theme, even when Android system dark mode is enabled.
 */

// Brand accent (blue)
val TeledriveBlue = Color(0xFF2563EB)
val TeledriveBlueDark = Color(0xFF1D4ED8)
val TeledriveBlueContainer = Color(0xFFDBEAFE)
val TeledriveOnBlueContainer = Color(0xFF1E3A8A)

// Secondary / supporting accent (indigo)
val TeledriveIndigo = Color(0xFF4F46E5)
val TeledriveIndigoContainer = Color(0xFFE0E7FF)
val TeledriveOnIndigoContainer = Color(0xFF312E81)

// Tertiary (teal, used sparingly)
val TeledriveTeal = Color(0xFF0D9488)
val TeledriveTealContainer = Color(0xFFCCFBF1)
val TeledriveOnTealContainer = Color(0xFF134E4A)

// Backgrounds & surfaces
val Surface = Color(0xFFFFFFFF)
val SurfaceDim = Color(0xFFF8FAFC)
val SurfaceContainer = Color(0xFFF1F5F9)
val SurfaceContainerHigh = Color(0xFFE9EEF5)
val Background = Color(0xFFF6F8FB)

// Text / content
val OnSurface = Color(0xFF0F172A)
val OnSurfaceVariant = Color(0xFF475569)
val Outline = Color(0xFFCBD5E1)
val OutlineVariant = Color(0xFFE2E8F0)

// Status
val ErrorRed = Color(0xFFDC2626)
val ErrorContainer = Color(0xFFFEE2E2)
val OnErrorContainer = Color(0xFF7F1D1D)
val SuccessGreen = Color(0xFF16A34A)
val SuccessContainer = Color(0xFFDCFCE7)
val WarningAmber = Color(0xFFD97706)
val WarningContainer = Color(0xFFFEF3C7)
