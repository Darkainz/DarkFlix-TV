package com.darkflix.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

private val DarkFlixDarkColorScheme = darkColorScheme(
    primary = DarkFlixPrimary,
    onPrimary = DarkFlixOnPrimary,
    primaryContainer = DarkFlixPrimaryContainer,
    onPrimaryContainer = DarkFlixTextPrimary,
    secondary = DarkFlixSecondary,
    onSecondary = DarkFlixTextPrimary,
    background = DarkFlixBackground,
    onBackground = DarkFlixTextPrimary,
    surface = DarkFlixSurface,
    onSurface = DarkFlixTextPrimary,
    surfaceVariant = DarkFlixSurfaceVariant,
    onSurfaceVariant = DarkFlixTextSecondary,
    error = DarkFlixError,
    onError = DarkFlixBackground,
)

@Composable
fun DarkFlixTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = DarkFlixDarkColorScheme,
        typography = DarkFlixTypography,
        content = content,
    )
}
