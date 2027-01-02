package com.darkflix.tv.ui.components

import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.DarkFlixCardTitleStyle
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Void

/**
 * Image that walks a list of candidate URLs: when one fails, the next one is tried; when all fail (or
 * the list is empty) a neutral "not found" placeholder stays visible. A shimmer shows while loading.
 */
@Composable
fun FallbackImage(
    urls: List<String>,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    fallbackLabel: String = stringResource(R.string.image_not_found),
    contentScale: ContentScale = ContentScale.Crop,
) {
    var index by remember(urls) { mutableIntStateOf(0) }
    var loading by remember(urls) { mutableStateOf(urls.isNotEmpty()) }
    var failed by remember(urls) { mutableStateOf(urls.isEmpty()) }
    Box(modifier = modifier) {
        // Composing it under every loaded image costs a subcomposition and hidden draw commands per card.
        if (failed) ArtworkNotFound(label = fallbackLabel, modifier = Modifier.fillMaxSize())
        if (loading) ArtworkLoadingPlaceholder(Modifier.fillMaxSize())
        val url = urls.getOrNull(index)
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { loading = false },
                onError = {
                    if (index + 1 < urls.size) {
                        index++
                    } else {
                        loading = false
                        failed = true
                    }
                },
            )
        }
    }
}

/**
 * Portrait poster card (2:3) with the title and a short line below. [badges] are drawn on the artwork
 * (source names in search results, "Vu"...). The card reports focus so the home hero can follow it.
 * Without a [width] the card fills its grid cell and keeps the 2:3 format.
 */
@Composable
fun MediaPosterCard(
    media: Media,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    badges: List<String> = emptyList(),
    subtitle: String? = media.releaseYear?.let { "$it · ${media.badgeLabel}" } ?: media.badgeLabel,
    width: Dp? = DarkFlixSizes.PosterWidth,
) {
    var focused by remember(media.id) { mutableStateOf(false) }
    Column(modifier = modifier.cardWidth(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DarkFlixCard(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier
                .fillMaxWidth()
                .artworkHeight(width?.let { it * (DarkFlixSizes.PosterHeight / DarkFlixSizes.PosterWidth) }, POSTER_RATIO)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocused?.invoke()
                },
        ) {
            FallbackImage(
                urls = remember(media) { posterUrls(media) },
                contentDescription = stringResource(R.string.poster_of, media.title),
                fallbackLabel = media.title,
                modifier = Modifier.fillMaxSize(),
            )
            if (badges.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    badges.take(MAX_BADGES).forEach { DarkFlixBadge(it) }
                    if (badges.size > MAX_BADGES) DarkFlixBadge("+${badges.size - MAX_BADGES}")
                }
            }
        }
        Column {
            Text(
                text = media.title,
                style = DarkFlixCardTitleStyle,
                color = Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (focused) Bone else Mist,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Landscape card (16:9) for "Continuer à regarder": backdrop, progress bar and
 * "S2 E5 · 12 min restantes" under the title. Without a [width] the card fills its grid cell.
 */
@Composable
fun ContinueWatchingCard(
    media: Media,
    progress: WatchProgress,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onFocused: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    width: Dp? = DarkFlixSizes.LandscapeWidth,
) {
    var focused by remember(media.id) { mutableStateOf(false) }
    Column(modifier = modifier.cardWidth(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        DarkFlixCard(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier
                .fillMaxWidth()
                .artworkHeight(width?.let { it * (DarkFlixSizes.LandscapeHeight / DarkFlixSizes.LandscapeWidth) }, LANDSCAPE_RATIO)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) onFocused?.invoke()
                },
        ) {
            FallbackImage(
                urls = remember(media) { backdropUrls(media) },
                contentDescription = stringResource(R.string.image_of, media.title),
                fallbackLabel = media.title,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Void.copy(alpha = 0.95f)))),
            ) {
                Text(
                    text = media.title,
                    style = DarkFlixCardTitleStyle,
                    color = Bone,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 10.dp, bottom = 16.dp),
                )
            }
            WatchProgressBar(
                fraction = progress.fraction,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
        Text(
            text = MediaFormat.progressLabel(progress),
            style = MaterialTheme.typography.bodySmall,
            color = if (focused) Bone else Mist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Last tile of a home row: opens the full section ("Voir tout"). */
@Composable
fun SeeAllCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = DarkFlixSizes.PosterWidth,
) {
    Column(modifier = modifier.width(width)) {
        DarkFlixCard(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(width * (DarkFlixSizes.PosterHeight / DarkFlixSizes.PosterWidth)),
            shape = DarkFlixShapes.Card,
        ) {
            Column(
                modifier = Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.size(32.dp),
                )
                Text(
                    text = stringResource(R.string.see_all),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

/**
 * A fixed width in a row, the whole cell in a grid: a grid imposes its column width anyway. In a grid the
 * focus also scrolls to the text below the artwork, which a short grid would cut off.
 */
private fun Modifier.cardWidth(width: Dp?): Modifier =
    if (width != null) width(width) else fillMaxWidth().bringWholeIntoView()

private fun Modifier.artworkHeight(height: Dp?, ratio: Float): Modifier =
    if (height != null) height(height) else aspectRatio(ratio)

private const val POSTER_RATIO = 2f / 3f
private const val LANDSCAPE_RATIO = 16f / 9f
private const val MAX_BADGES = 3
