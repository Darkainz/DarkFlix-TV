package com.darkflix.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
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

/** Layout tokens: TV overscan-safe margins and common gaps. */
object DarkFlixSpacing {
    /** Horizontal safe margin (5 % of 960 dp). */
    val ScreenHorizontal = 48.dp
    /** Vertical safe margin (5 % of 540 dp). */
    val ScreenVertical = 27.dp
    val CardGap = 12.dp
    val ButtonGap = 10.dp
    val RowGap = 28.dp
    val TopBarHeight = 36.dp
    val TopBarTop = 20.dp

}

/** Sizes of the recurring artwork formats. */
object DarkFlixSizes {
    val PosterWidth = 130.dp
    val PosterHeight = 171.dp
    val LandscapeWidth = 150.dp
    val LandscapeHeight = 85.dp
    val EpisodeThumbWidth = 205.dp
    val EpisodeThumbHeight = 115.dp
    val CastPhoto = 96.dp
}
