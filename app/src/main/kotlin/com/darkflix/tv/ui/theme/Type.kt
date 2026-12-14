package com.darkflix.tv.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Typography

private fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.sp,
)

/**
 * DarkFlix type scale, tuned for a 1920x1080 screen read from three metres.
 *
 * - display*: hero titles (displayLarge on the home and details heroes).
 * - headline*: screen titles and section headers.
 * - title*: card titles, row titles.
 * - body*: synopses and descriptions.
 * - label*: buttons, chips, badges and metadata lines.
 */
val DarkFlixTypography = Typography(
    displayLarge = style(size = 44, line = 50, weight = FontWeight.Bold, tracking = -0.5),
    displayMedium = style(size = 38, line = 44, weight = FontWeight.Bold),
    displaySmall = style(size = 32, line = 38, weight = FontWeight.Medium),
    headlineLarge = style(size = 30, line = 36, weight = FontWeight.SemiBold),
    headlineMedium = style(size = 26, line = 32, weight = FontWeight.Medium),
    headlineSmall = style(size = 22, line = 28, weight = FontWeight.SemiBold),
    titleLarge = style(size = 21, line = 28, weight = FontWeight.Medium),
    titleMedium = style(size = 18, line = 24, weight = FontWeight.Medium),
    titleSmall = style(size = 16, line = 22, weight = FontWeight.Medium),
    bodyLarge = style(size = 17, line = 24),
    bodyMedium = style(size = 15, line = 22),
    bodySmall = style(size = 13, line = 18),
    labelLarge = style(size = 15, line = 20, weight = FontWeight.Medium),
    labelMedium = style(size = 13, line = 18, weight = FontWeight.Medium),
    labelSmall = style(size = 12, line = 16, weight = FontWeight.Medium, tracking = 0.2),
)
