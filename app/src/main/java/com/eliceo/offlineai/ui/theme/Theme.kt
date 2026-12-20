package com.eliceo.offlineai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val AppColorScheme = darkColorScheme(
    primary = AppCream,
    onPrimary = AppBackground,
    primaryContainer = AppSurface,
    onPrimaryContainer = AppCream,

    secondary = AppCream,
    onSecondary = AppBackground,
    secondaryContainer = AppSurfaceHigh,
    onSecondaryContainer = AppCream,

    tertiary = AppCream,
    onTertiary = AppBackground,

    background = AppBackground,
    onBackground = AppCream,

    surface = AppBackground,
    onSurface = AppCream,
    surfaceVariant = AppSurface,
    onSurfaceVariant = AppMuted,
    surfaceContainerLowest = AppBackground,
    surfaceContainerLow = AppBackground,
    surfaceContainer = AppSurface,
    surfaceContainerHigh = AppSurface,
    surfaceContainerHighest = AppSurface,

    outline = AppBorder,
    outlineVariant = AppBorder,

    error = AppError,
    onError = AppBackground,
    scrim = Color.Black
)

@Composable
fun OfflineAITheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppColorScheme,
        typography = Typography,
        content = content
    )
}
