package com.darkflix.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Shapes shared by DarkFlix surfaces. */
object DarkFlixShapes {
    val Pill = RoundedCornerShape(50)
    val Card = RoundedCornerShape(8.dp)
    val SettingsRow = RoundedCornerShape(10.dp)
    val Panel = RoundedCornerShape(10.dp)
    val SearchField = RoundedCornerShape(12.dp)
    val Dialog = RoundedCornerShape(14.dp)
    val Badge = RoundedCornerShape(4.dp)

}

/**
 * Focus feedback tokens. The focus treatment itself is migrated with the base components in step 3.
 */
object DarkFlixFocus {
    val BorderWidth = 1.5.dp
    const val CardScale = 1.08f
    const val ListItemScale = 1.02f
    const val ButtonScale = 1.05f
    const val ChipScale = 1.04f

    /** Vertical grid padding: a lazy grid clips its edges, the scaled card and halo need this room. */
    val GridInset = 24.dp
}

/** Picks a value for the current device: the TV one is the reference, the others are tuned on a phone. */
@Composable
@ReadOnlyComposable
private fun <T> byDevice(tv: T, tablet: T, phone: T): T = when (LocalFormFactor.current) {
    FormFactor.TV -> tv
    FormFactor.TABLET -> tablet
    FormFactor.PHONE -> phone
}

/** Layout tokens: TV overscan-safe margins on a TV, tighter ones on a phone, and common gaps. */
object DarkFlixSpacing {
    /** Horizontal margin (5 % of 960 dp on a TV). */
    val ScreenHorizontal: Dp @Composable @ReadOnlyComposable get() = byDevice(48.dp, 32.dp, 16.dp)
    /** Vertical margin (5 % of 540 dp on a TV). */
    val ScreenVertical: Dp @Composable @ReadOnlyComposable get() = byDevice(27.dp, 20.dp, 12.dp)
    val CardGap: Dp @Composable @ReadOnlyComposable get() = byDevice(12.dp, 12.dp, 10.dp)
    val ButtonGap = 10.dp
    val RowGap: Dp @Composable @ReadOnlyComposable get() = byDevice(28.dp, 24.dp, 20.dp)
    val TopBarHeight = 36.dp
    val TopBarTop: Dp @Composable @ReadOnlyComposable get() = byDevice(20.dp, 20.dp, 8.dp)
    /** Height of the phone bottom navigation bar. */
    val BottomBarHeight = 56.dp
}

/** Sizes of the recurring artwork formats. */
object DarkFlixSizes {
    val PosterWidth: Dp @Composable @ReadOnlyComposable get() = byDevice(130.dp, 140.dp, 108.dp)
    /** Narrowest poster of a grid, which then widens to fill its column: six columns on a TV, three on a phone. */
    val GridPosterMinWidth: Dp @Composable @ReadOnlyComposable get() = byDevice(130.dp, 120.dp, 100.dp)
    val PosterHeight: Dp @Composable @ReadOnlyComposable get() = byDevice(171.dp, 184.dp, 142.dp)
    val LandscapeWidth: Dp @Composable @ReadOnlyComposable get() = byDevice(150.dp, 170.dp, 148.dp)
    val LandscapeHeight: Dp @Composable @ReadOnlyComposable get() = byDevice(85.dp, 96.dp, 84.dp)
    val EpisodeThumbWidth: Dp @Composable @ReadOnlyComposable get() = byDevice(205.dp, 205.dp, 132.dp)
    val EpisodeThumbHeight: Dp @Composable @ReadOnlyComposable get() = byDevice(115.dp, 115.dp, 74.dp)
    val CastPhoto: Dp @Composable @ReadOnlyComposable get() = byDevice(96.dp, 96.dp, 72.dp)
}
