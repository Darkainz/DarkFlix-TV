package com.darkflix.tv.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.sp
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void

private fun font(name: String, weight: FontWeight, style: FontStyle = FontStyle.Normal) =
    Font(resource = "fonts/$name.ttf", weight = weight, style = style)

private val Serif by lazy {
    FontFamily(
        font("cormorant_garamond_bold", FontWeight.Bold),
        font("cormorant_garamond_semibold", FontWeight.SemiBold),
        font("cormorant_garamond_semibold_italic", FontWeight.SemiBold, FontStyle.Italic),
    )
}
private val Sans by lazy {
    FontFamily(
        font("inter_regular", FontWeight.Normal),
        font("inter_medium", FontWeight.Medium),
        font("inter_semibold", FontWeight.SemiBold),
        font("inter_bold", FontWeight.Bold),
        font("inter_extrabold", FontWeight.ExtraBold),
    )
}

private fun text(size: Int, line: Int, family: FontFamily, weight: FontWeight, style: FontStyle = FontStyle.Normal, tracking: Double = 0.0) =
    TextStyle(
        fontFamily = family, fontWeight = weight, fontStyle = style,
        fontSize = size.sp, lineHeight = line.sp, letterSpacing = (size * tracking).sp,
    )

val LogoStyle get() = text(16, 22, Serif, FontWeight.Bold, tracking = 0.42)
val EyebrowStyle get() = text(11, 16, Sans, FontWeight.Bold, tracking = 0.24)

/** The Android app's type scale, a little larger where a PC is read from closer than a TV. */
@Composable
fun DarkFlixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Ember, onPrimary = OnEmber, background = Void, onBackground = Bone,
            surface = Umbra, onSurface = Bone, onSurfaceVariant = Mist, surfaceContainerHigh = Umbra,
        ),
        typography = Typography(
            displayMedium = text(46, 50, Serif, FontWeight.Bold),
            headlineLarge = text(32, 36, Serif, FontWeight.SemiBold, FontStyle.Italic),
            headlineMedium = text(23, 28, Serif, FontWeight.SemiBold, FontStyle.Italic),
            headlineSmall = text(18, 20, Serif, FontWeight.Bold),
            titleMedium = text(15, 20, Sans, FontWeight.SemiBold),
            bodyLarge = text(14, 21, Sans, FontWeight.Normal),
            bodyMedium = text(13, 19, Sans, FontWeight.Normal),
            bodySmall = text(12, 16, Sans, FontWeight.Normal),
            labelLarge = text(14, 20, Sans, FontWeight.SemiBold),
            labelMedium = text(13, 18, Sans, FontWeight.SemiBold),
            labelSmall = text(10, 13, Sans, FontWeight.ExtraBold, tracking = 0.08),
        ),
        content = content,
    )
}
