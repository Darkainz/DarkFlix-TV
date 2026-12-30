package com.darkflix.tv.ui.components

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Material "download" (arrow onto a tray); material-icons-core does not ship it. */
val DownloadIcon: ImageVector by lazy {
    ImageVector.Builder("Download", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(pathData = addPathNodes("M5,20h14v-2H5V20z M19,9h-4V3H9v6H5l7,7L19,9z"), fill = SolidColor(Color.White))
        .build()
}
