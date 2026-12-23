package com.darkflix.tv.ui.components

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Dusk
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Void

/**
 * Screen header with an optional "Retour" button and a title/subtitle.
 * (Also used by the player screens; keep the signature.)
 */
@Composable
fun TvScreenHeader(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
    ) {
        if (onBack != null) {
            DarkFlixButton(text = stringResource(R.string.back), onClick = onBack, icon = Icons.AutoMirrored.Filled.ArrowBack)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = BoneSoft,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Neutral placeholder drawn when an artwork is missing or failed to load. */
@Composable
fun ArtworkNotFound(
    label: String,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier) {
        val wideArtwork = maxWidth >= maxHeight && maxWidth >= 130.dp && maxHeight >= 80.dp
        if (wideArtwork) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(Void, Dusk)))
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Eclipse(Modifier.size(52.dp))
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = Mist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Glass08)
                    .padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                androidx.compose.foundation.Canvas(modifier = Modifier.size(30.dp)) {
                    val iconColor = Mist
                    val strokeWidth = 2.dp.toPx()
                    drawRoundRect(
                        color = iconColor,
                        topLeft = Offset(size.width * 0.12f, size.height * 0.16f),
                        size = androidx.compose.ui.geometry.Size(size.width * 0.76f, size.height * 0.68f),
                        cornerRadius = CornerRadius(3.dp.toPx()),
                        style = Stroke(strokeWidth),
                    )
                    drawCircle(
                        color = iconColor,
                        radius = size.minDimension * 0.07f,
                        center = Offset(size.width * 0.37f, size.height * 0.39f),
                    )
                    val landscape = Path().apply {
                        moveTo(size.width * 0.2f, size.height * 0.72f)
                        lineTo(size.width * 0.43f, size.height * 0.5f)
                        lineTo(size.width * 0.57f, size.height * 0.63f)
                        lineTo(size.width * 0.68f, size.height * 0.52f)
                        lineTo(size.width * 0.8f, size.height * 0.72f)
                    }
                    drawPath(landscape, iconColor, style = Stroke(strokeWidth))
                    drawLine(
                        color = iconColor,
                        start = Offset(size.width * 0.18f, size.height * 0.84f),
                        end = Offset(size.width * 0.82f, size.height * 0.16f),
                        strokeWidth = strokeWidth,
                    )
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.Center,
                    color = Mist,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
