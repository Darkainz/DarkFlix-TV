package com.darkflix.tv.ui.theme

import androidx.compose.runtime.Composable
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

private val DarkFlixDarkColorScheme = darkColorScheme(
    primary = Ember,
    onPrimary = OnEmber,
    primaryContainer = Ember,
    onPrimaryContainer = OnEmber,
    secondary = Mist,
    onSecondary = Void,
    background = Void,
    onBackground = Bone,
    surface = Umbra,
    onSurface = Bone,
    surfaceVariant = Glass15,
    onSurfaceVariant = BoneSoft,
    error = Error,
    onError = Void,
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
