package com.liliwatch.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

private val LiliDarkColorScheme = darkColorScheme(
    primary = LiliPrimary,
    onPrimary = LiliOnPrimary,
    primaryContainer = LiliPrimaryContainer,
    onPrimaryContainer = LiliTextPrimary,
    secondary = LiliSecondary,
    onSecondary = LiliTextPrimary,
    background = LiliBackground,
    onBackground = LiliTextPrimary,
    surface = LiliSurface,
    onSurface = LiliTextPrimary,
    surfaceVariant = LiliSurfaceVariant,
    onSurfaceVariant = LiliTextSecondary,
    error = LiliError,
    onError = LiliBackground,
)

@Composable
fun LiliWatchTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = LiliDarkColorScheme,
        typography = LiliTypography,
        content = content,
    )
}
