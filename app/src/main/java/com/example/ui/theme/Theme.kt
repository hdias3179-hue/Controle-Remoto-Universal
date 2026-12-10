package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.example.model.AppThemeMode

private val UniversalDarkColorScheme = darkColorScheme(
    primary = VioletPrimary,
    onPrimary = CrispWhite,
    primaryContainer = DeepVioletContainer,
    onPrimaryContainer = LavenderAccent,
    secondary = VioletGlow,
    onSecondary = CrispWhite,
    secondaryContainer = CharcoalHigh,
    onSecondaryContainer = CrispWhite,
    tertiary = StatusConnectedGreen,
    background = ObsidianBlack,
    onBackground = CrispWhite,
    surface = CharcoalSurface,
    onSurface = CrispWhite,
    surfaceVariant = CharcoalElevated,
    onSurfaceVariant = MutedSlate,
    surfaceContainerLow = CharcoalSurface,
    surfaceContainer = CharcoalElevated,
    surfaceContainerHigh = CharcoalHigh,
    outline = SteelBorder,
    error = StatusErrorCoral,
    onError = CrispWhite,
)

private val UniversalLightColorScheme = lightColorScheme(
    primary = LightPrimaryViolet,
    onPrimary = LightSurface,
    primaryContainer = LightSurfaceElevated,
    onPrimaryContainer = LightPrimaryViolet,
    secondary = VioletGlow,
    onSecondary = LightSurface,
    secondaryContainer = LightSurfaceElevated,
    onSecondaryContainer = LightTextPrimary,
    tertiary = StatusConnectedGreen,
    background = LightBackground,
    onBackground = LightTextPrimary,
    surface = LightSurface,
    onSurface = LightTextPrimary,
    surfaceVariant = LightSurfaceElevated,
    onSurfaceVariant = LightTextSecondary,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurfaceElevated,
    surfaceContainerHigh = LightBorder,
    outline = LightBorder,
    error = StatusErrorCoral,
    onError = LightSurface,
)

val UniversalShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun UniversalRemoteTheme(
    themeMode: AppThemeMode = AppThemeMode.DARK,
    content: @Composable () -> Unit,
) {
    val useDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val colors = if (useDark) UniversalDarkColorScheme else UniversalLightColorScheme

    MaterialTheme(
        colorScheme = colors,
        typography = AppTypography,
        shapes = UniversalShapes,
        content = content,
    )
}
