package com.darkflix.tv.ui.theme

import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Typography
import com.darkflix.tv.R

private val CormorantGaramond = FontFamily(
    Font(R.font.cormorant_garamond_bold, FontWeight.Bold, FontStyle.Normal),
    Font(R.font.cormorant_garamond_semibold, FontWeight.SemiBold, FontStyle.Normal),
    Font(R.font.cormorant_garamond_semibold_italic, FontWeight.SemiBold, FontStyle.Italic),
)

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal, FontStyle.Normal),
    Font(R.font.inter_medium, FontWeight.Medium, FontStyle.Normal),
    Font(R.font.inter_semibold, FontWeight.SemiBold, FontStyle.Normal),
    Font(R.font.inter_bold, FontWeight.Bold, FontStyle.Normal),
    Font(R.font.inter_extrabold, FontWeight.ExtraBold, FontStyle.Normal),
)

private fun style(
    size: Int,
    line: Int,
    family: FontFamily,
    weight: FontWeight,
    fontStyle: FontStyle = FontStyle.Normal,
    trackingEm: Double = 0.0,
) = TextStyle(
    fontFamily = family,
    fontWeight = weight,
    fontStyle = fontStyle,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = (size * trackingEm).sp,
)

/** Brand logo treatment: Cormorant Garamond Bold with the spec's wide tracking. */
val DarkFlixLogoStyle = style(19, 24, CormorantGaramond, FontWeight.Bold, trackingEm = 0.42)

/** Inter eyebrow treatment used for short uppercase section labels. */
val DarkFlixEyebrowStyle = style(11, 16, Inter, FontWeight.Bold, trackingEm = 0.24)

/** Extra-bold button label for primary Ember actions. */
val DarkFlixPrimaryButtonStyle = style(14, 20, Inter, FontWeight.ExtraBold)

/** Card-overlay title treatment from the visual spec. */
val DarkFlixCardTitleStyle = style(18, 20, CormorantGaramond, FontWeight.Bold)

/** Settings-row title treatment from the visual spec. */
val DarkFlixSettingsRowTitleStyle = style(15, 20, Inter, FontWeight.SemiBold)

/**
 * DarkFlix type scale. Cormorant Garamond is reserved for display and section titles;
 * Inter handles interface text and metadata.
 */
val DarkFlixTypography = Typography(
    displayLarge = style(62, 62, CormorantGaramond, FontWeight.Bold, trackingEm = 0.02),
    displayMedium = style(48, 50, CormorantGaramond, FontWeight.Bold),
    displaySmall = style(24, 28, CormorantGaramond, FontWeight.Bold),
    headlineLarge = style(32, 36, CormorantGaramond, FontWeight.SemiBold, FontStyle.Italic),
    headlineMedium = style(23, 28, CormorantGaramond, FontWeight.SemiBold, FontStyle.Italic),
    headlineSmall = DarkFlixCardTitleStyle,
    titleLarge = style(15, 20, Inter, FontWeight.SemiBold),
    titleMedium = style(14, 20, Inter, FontWeight.SemiBold),
    titleSmall = style(15, 20, Inter, FontWeight.SemiBold),
    bodyLarge = style(14, 21, Inter, FontWeight.Normal),
    bodyMedium = style(13, 18, Inter, FontWeight.Normal),
    bodySmall = style(11, 16, Inter, FontWeight.Normal),
    labelLarge = style(14, 20, Inter, FontWeight.SemiBold),
    labelMedium = style(13, 18, Inter, FontWeight.SemiBold),
    labelSmall = style(9, 12, Inter, FontWeight.ExtraBold, trackingEm = 0.1),
)
