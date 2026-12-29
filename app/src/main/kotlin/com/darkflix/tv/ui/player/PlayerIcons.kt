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

    /** Two stacked servers: the sources of a title, apart from the track settings. */
    val Sources = stroked(
        "Sources",
        "M4 4 H20 V10.5 H4 Z",
        "M4 13.5 H20 V20 H4 Z",
        "M7.5 7.25 H7.6 M11 7.25 H11.1",
        "M7.5 16.75 H7.6 M11 16.75 H11.1",
    )

    // Only the Windows player uses these.
    val Fullscreen = stroked("Fullscreen", "M4 9 V4 H9 M15 4 H20 V9 M20 15 V20 H15 M9 20 H4 V15")
    val FullscreenExit = stroked("FullscreenExit", "M9 4 V9 H4 M20 9 H15 V4 M15 20 V15 H20 M4 15 H9 V20")
    val AudioTrack = stroked("AudioTrack", "M4 15 V12 A8 8 0 0 1 20 12 V15", "M4 14 H7 V20 H4 Z M17 14 H20 V20 H17 Z")
    val PictureFit = stroked("PictureFit", "M3 5 H21 V19 H3 Z M7 12 H17 M9.5 9.5 L7 12 L9.5 14.5 M14.5 9.5 L17 12 L14.5 14.5")
    val Speed = stroked("Speed", "M4.5 18 A9 9 0 1 1 19.5 18", "M12 14 L16 9")
    val Keyboard = stroked("Keyboard", "M3 6 H21 V18 H3 Z M7 10 H7.1 M10.3 10 H10.4 M13.6 10 H13.7 M17 10 H17.1 M8 14.5 H16")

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
