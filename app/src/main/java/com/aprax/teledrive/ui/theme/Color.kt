package com.aprax.teledrive.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * TeleDrive - Aprax palette, modelled on Google Drive's Material 3 look.
 *
 * The app is intentionally Light-only: a clean white surface hierarchy with
 * Google's blue accent. Do not add dark values here — the app must never fall
 * back to a dark theme, even when Android system dark mode is enabled.
 */

// Google blue accent
val TeledriveBlue = Color(0xFF0B57D0)
val TeledriveBlueDark = Color(0xFF0842A0)
val TeledriveBlueContainer = Color(0xFFD3E3FD)
val TeledriveOnBlueContainer = Color(0xFF041E49)

// Supporting accents (Google's secondary/sky tones)
val TeledriveIndigo = Color(0xFF00639B)
val TeledriveIndigoContainer = Color(0xFFC2E7FF)
val TeledriveOnIndigoContainer = Color(0xFF001D35)

// Tertiary (Google teal)
val TeledriveTeal = Color(0xFF006A6A)
val TeledriveTealContainer = Color(0xFF9DF1F1)
val TeledriveOnTealContainer = Color(0xFF002020)

// Backgrounds & surfaces
val Surface = Color(0xFFFFFFFF)
val SurfaceDim = Color(0xFFF8FAFD)
val SurfaceContainer = Color(0xFFF0F4F9)
val SurfaceContainerHigh = Color(0xFFE9EEF6)
val Background = Color(0xFFF8FAFD)

// Text / content
val OnSurface = Color(0xFF1F1F1F)
val OnSurfaceVariant = Color(0xFF444746)
val Outline = Color(0xFF747775)
val OutlineVariant = Color(0xFFC4C7C5)

// Status
val ErrorRed = Color(0xFFB3261E)
val ErrorContainer = Color(0xFFF9DEDC)
val OnErrorContainer = Color(0xFF410E0B)
val SuccessGreen = Color(0xFF0F9D58)
val SuccessContainer = Color(0xFFDCF3E4)
val WarningAmber = Color(0xFFF4B400)
val WarningContainer = Color(0xFFFEF3D3)

/**
 * File-type accents, following Google Drive's icon colours so a file is
 * recognisable at a glance: documents blue, spreadsheets green, presentations
 * yellow, PDFs red, and so on.
 */
object DriveColors {
    val Docs = Color(0xFF4285F4)
    val Sheets = Color(0xFF0F9D58)
    val Slides = Color(0xFFF4B400)
    val Pdf = Color(0xFFEA4335)
    val Image = Color(0xFFD93025)
    val Video = Color(0xFFEA4335)
    val Audio = Color(0xFFF29900)
    val Archive = Color(0xFF5F6368)
    val Code = Color(0xFF1A73E8)
    val Text = Color(0xFF5F6368)
    val Generic = Color(0xFF5F6368)
    val Folder = Color(0xFF5F6368)
}
