package com.darkflix.tv.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.darkflix.tv.ui.theme.Corona
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Void

/** Static DarkFlix eclipse mark for logos and missing wide artwork. */
@Composable
fun Eclipse(modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val diameter = size.minDimension
        val center = Offset(size.width / 2, size.height / 2)

        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Ember.copy(alpha = 0.35f), Color.Transparent),
                center = center,
                radius = diameter * 0.5f,
            ),
            radius = diameter * 0.5f,
            center = center,
        )
        drawCircle(color = Void, radius = diameter * 0.28f, center = center)
        drawCircle(
            brush = Brush.sweepGradient(
                colors = listOf(Corona, Ember, Corona),
                center = center,
            ),
            radius = diameter * 0.32f,
            center = center,
            style = Stroke(width = 1.5.dp.toPx()),
        )
    }
}
