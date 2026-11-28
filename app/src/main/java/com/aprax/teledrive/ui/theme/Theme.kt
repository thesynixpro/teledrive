package com.aprax.teledrive.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Additional semantic colors that Material 3 does not define (success/warning),
 * plus the exact neutral surface steps used across the app.
 */
data class ExtendedColors(
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val cardBorder: Color,
    val divider: Color
)

val LocalExtendedColors = staticCompositionLocalOf {
    ExtendedColors(
        success = SuccessGreen,
        successContainer = SuccessContainer,
        onSuccessContainer = Color(0xFF14532D),
        warning = WarningAmber,
        warningContainer = WarningContainer,
        onWarningContainer = Color(0xFF78350F),
        cardBorder = OutlineVariant,
        divider = OutlineVariant
    )
}

/**
 * The single, permanent color scheme for TeleDrive - Aprax.
 *
 * It is a Light scheme by design. There is deliberately no dark variant and the
 * theme never consults [isSystemInDarkTheme], so enabling Android system dark
 * mode has no effect on the app.
 */
private val LightColors = lightColorScheme(
    primary = TeledriveBlue,
    onPrimary = Color.White,
    primaryContainer = TeledriveBlueContainer,
    onPrimaryContainer = TeledriveOnBlueContainer,
    secondary = TeledriveIndigo,
    onSecondary = Color.White,
    secondaryContainer = TeledriveIndigoContainer,
    onSecondaryContainer = TeledriveOnIndigoContainer,
    tertiary = TeledriveTeal,
    onTertiary = Color.White,
    tertiaryContainer = TeledriveTealContainer,
    onTertiaryContainer = TeledriveOnTealContainer,
    background = Background,
    onBackground = OnSurface,
    surface = Surface,
    onSurface = OnSurface,
    surfaceVariant = SurfaceContainer,
    onSurfaceVariant = OnSurfaceVariant,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = SurfaceDim,
    surfaceContainer = SurfaceContainer,
    surfaceContainerHigh = SurfaceContainerHigh,
    surfaceContainerHighest = SurfaceContainerHigh,
    surfaceTint = TeledriveBlue,
    inverseSurface = OnSurface,
    inverseOnSurface = Color(0xFFF8FAFC),
    inversePrimary = TeledriveBlueContainer,
    outline = Outline,
    outlineVariant = OutlineVariant,
    error = ErrorRed,
    onError = Color.White,
    errorContainer = ErrorContainer,
    onErrorContainer = OnErrorContainer,
    scrim = Color(0xFF000000)
)

/**
 * Applies the TeleDrive - Aprax Material 3 light theme and configures the
 * system bars for a light background (dark icons). Intentionally ignores system
 * dark mode.
 */
@Composable
fun TeleDriveTheme(
    // Accepted for API familiarity but ignored on purpose — the app is always light.
    @Suppress("UNUSED_PARAMETER") darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val extended = ExtendedColors(
        success = SuccessGreen,
        successContainer = SuccessContainer,
        onSuccessContainer = Color(0xFF14532D),
        warning = WarningAmber,
        warningContainer = WarningContainer,
        onWarningContainer = Color(0xFF78350F),
        cardBorder = OutlineVariant,
        divider = OutlineVariant
    )

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            // Force light system-bar appearance regardless of the OS setting.
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = true
            controller.isAppearanceLightNavigationBars = true
        }
    }

    CompositionLocalProvider(LocalExtendedColors provides extended) {
        MaterialTheme(
            colorScheme = LightColors,
            typography = TeleDriveTypography,
            shapes = TeleDriveShapes,
            content = content
        )
    }
}

/** Convenience accessor: `MaterialTheme.extended.success`. */
val MaterialTheme.extended: ExtendedColors
    @Composable
    get() = LocalExtendedColors.current
