package com.darkflix.tv.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

/** Shapes shared by every DarkFlix surface, so cards, buttons and chips look like one family. */
object DarkFlixShapes {
    val Card = RoundedCornerShape(12.dp)
    val Button = RoundedCornerShape(10.dp)
    val Chip = RoundedCornerShape(50)
    val Badge = RoundedCornerShape(6.dp)
    val Dialog = RoundedCornerShape(18.dp)
    val Rail = RoundedCornerShape(10.dp)
}

/**
 * Focus feedback tokens. At ten feet the focused element must stand out without ambiguity:
 * a bright border plus a slight scale-up, identical across cards and buttons.
 */
object DarkFlixFocus {
    val BorderWidth = 3.dp
    const val CardScale = 1.06f
    const val ListItemScale = 1.02f
    const val ButtonScale = 1.05f
    const val ChipScale = 1.04f
}

/** Layout tokens: TV overscan-safe margins and common gaps. */
object DarkFlixSpacing {
    /** Horizontal safe margin (5 % of 960 dp). */
    val ScreenHorizontal = 48.dp
    /** Vertical safe margin (5 % of 540 dp). */
    val ScreenVertical = 27.dp
    val RowGap = 28.dp
    val ItemGap = 18.dp
    /** Width of the collapsed navigation rail; content starts after it. */
    val RailCollapsed = 84.dp
    val RailExpanded = 260.dp
}

/** Sizes of the recurring artwork formats. */
object DarkFlixSizes {
    val PosterWidth = 150.dp
    val PosterHeight = 225.dp
    val LandscapeWidth = 300.dp
    val LandscapeHeight = 169.dp
    val EpisodeThumbWidth = 192.dp
    val EpisodeThumbHeight = 108.dp
    val CastPhoto = 96.dp
}
