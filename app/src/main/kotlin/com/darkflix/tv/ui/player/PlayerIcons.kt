package com.darkflix.tv.ui.player

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The few transport icons missing from material-icons-core, drawn on a 24 grid and tinted by the Icon composable. */
internal object PlayerIcons {
    val Play = filled("Play", "M7 4.5 L20 12 L7 19.5 Z")
    val Pause = filled("Pause", "M6 5 h4 v14 h-4 Z M14 5 h4 v14 h-4 Z")
    // Circular arrows, the skip length being written inside by the button.
    val Replay = stroked("Replay", "M4 12.5 A8 8 0 1 0 12 4.5 H8 M10.5 2 L8 4.5 L10.5 7")
    val Forward = stroked("Forward", "M20 12.5 A8 8 0 1 1 12 4.5 H16 M13.5 2 L16 4.5 L13.5 7")
    val Previous = filled("Previous", "M6 5 h2.5 v14 h-2.5 Z M19 5 v14 L9 12 Z")
    val Next = filled("Next", "M15.5 5 h2.5 v14 h-2.5 Z M5 5 L15 12 L5 19 Z")
    val Volume = stroked("Volume", "M4 9 V15 H8 L13 19 V5 L8 9 Z", "M16 9 A4 4 0 0 1 16 15", "M18 6 A8 8 0 0 1 18 18")
    val VolumeOff = stroked("VolumeOff", "M4 9 V15 H8 L13 19 V5 L8 9 Z", "M17 9 L22 14", "M22 9 L17 14")
    val Subtitles = stroked("Subtitles", "M3 6 H21 V18 H3 Z M6.5 11 H9.5 M12.5 11 H17.5 M6.5 14.5 H11.5 M14.5 14.5 H17.5")
    val Settings = stroked(
        "Settings",
        "M4 7 H13 M17 7 H20 M15 5 V9 M4 12 H7 M11 12 H20 M9 10 V14 M4 17 H15 M19 17 H20 M17 15 V19",
    )

    private fun filled(name: String, path: String): ImageVector =
        builder(name).addPath(pathData = addPathNodes(path), fill = SolidColor(Color.White)).build()

    private fun stroked(name: String, vararg paths: String): ImageVector = builder(name).apply {
        paths.forEach {
            addPath(
                pathData = addPathNodes(it),
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }.build()

    private fun builder(name: String) =
        ImageVector.Builder(name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
}
