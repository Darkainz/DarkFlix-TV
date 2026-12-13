package com.darkflix.tv.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.theme.DarkFlixAccentOrange
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocusBorder
import com.darkflix.tv.ui.theme.DarkFlixPrimary
import com.darkflix.tv.ui.theme.DarkFlixPrimaryContainer
import com.darkflix.tv.ui.theme.DarkFlixSubtleBorder
import com.darkflix.tv.ui.theme.DarkFlixSurface
import com.darkflix.tv.ui.theme.DarkFlixSurfaceElevated
import com.darkflix.tv.ui.theme.DarkFlixSurfaceVariant
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

enum class RailDestination {
    HOME,
    SEARCH,
    CATALOG,
    LIST,
    HISTORY,
    SETTINGS,
}

/**
 * Compact Stremio/Crunchyroll-style left navigation rail that smoothly expands when focused.
 */
@Composable
fun TvNavigationRail(
    selected: RailDestination,
    onSelectHome: () -> Unit,
    onSelectSearch: () -> Unit,
    onSelectSettings: () -> Unit,
    onSelectCatalog: () -> Unit = {},
    onSelectList: () -> Unit = {},
    onSelectHistory: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val railExpanded = true

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(220.dp)
            .background(DarkFlixSurface)
            .border(width = 1.dp, color = DarkFlixSubtleBorder.copy(alpha = 0.6f))
            .padding(horizontal = 12.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(DarkFlixPrimary),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            if (railExpanded) {
                Text(
                    text = "DarkFlix TV",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 21.sp,
                    ),
                    color = DarkFlixTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            RailNavItem(
                icon = Icons.Filled.Home,
                label = "Accueil",
                expanded = railExpanded,
                isSelected = selected == RailDestination.HOME,
                onClick = onSelectHome,
            )
            RailNavItem(
                icon = Icons.Filled.Search,
                label = "Rechercher",
                expanded = railExpanded,
                isSelected = selected == RailDestination.SEARCH,
                onClick = onSelectSearch,
            )
            RailNavItem(
                icon = Icons.Filled.Home,
                label = "Catalogue",
                expanded = railExpanded,
                isSelected = selected == RailDestination.CATALOG,
                onClick = onSelectCatalog,
            )
            RailNavItem(
                icon = Icons.Filled.PlayArrow,
                label = "Ma liste",
                expanded = railExpanded,
                isSelected = selected == RailDestination.LIST,
                onClick = onSelectList,
            )
            RailNavItem(
                icon = Icons.Filled.Settings,
                label = "Historique",
                expanded = railExpanded,
                isSelected = selected == RailDestination.HISTORY,
                onClick = onSelectHistory,
            )
            RailNavItem(
                icon = Icons.Filled.Settings,
                label = "Réglages",
                expanded = railExpanded,
                isSelected = selected == RailDestination.SETTINGS,
                onClick = onSelectSettings,
            )
        }
        }

        Text(
            text = "v0.1 · Prototype",
            style = MaterialTheme.typography.bodyMedium,
            color = DarkFlixTextMuted,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp),
        )
    }
}

@Composable
private fun RailNavItem(
    icon: ImageVector,
    label: String,
    expanded: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bgColor = when {
        focused -> DarkFlixPrimaryContainer
        isSelected -> DarkFlixSurfaceVariant
        else -> Color.Transparent
    }

    Card(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .onFocusChanged { focused = it.isFocused },
        shape = CardDefaults.shape(shape = RoundedCornerShape(10.dp)),
        colors = CardDefaults.colors(
            containerColor = bgColor,
            focusedContainerColor = DarkFlixPrimaryContainer,
        ),
        scale = CardDefaults.scale(focusedScale = 1.01f),
        border = CardDefaults.border(
            focusedBorder = Border(
                border = BorderStroke(2.dp, DarkFlixFocusBorder),
                shape = RoundedCornerShape(12.dp),
            ),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (focused || isSelected) DarkFlixTextPrimary else DarkFlixTextSecondary,
                modifier = Modifier.size(22.dp),
            )
            if (expanded) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    color = DarkFlixTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

/**
 * TV-friendly header with clear Back button and title.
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
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (onBack != null) {
            Button(
                onClick = onBack,
                shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                colors = ButtonDefaults.colors(
                    containerColor = DarkFlixSurfaceElevated,
                    contentColor = DarkFlixTextPrimary,
                    focusedContainerColor = DarkFlixPrimaryContainer,
                    focusedContentColor = DarkFlixTextPrimary,
                ),
                border = ButtonDefaults.border(
                    focusedBorder = Border(
                        border = BorderStroke(2.dp, DarkFlixFocusBorder),
                        shape = RoundedCornerShape(10.dp),
                    ),
                ),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Retour",
                        modifier = Modifier.size(18.dp),
                    )
                    Text(text = "Retour", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium,
                color = DarkFlixTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = DarkFlixTextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun GenrePill(
    text: String,
    accentColor: Color = DarkFlixPrimary,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
            color = accentColor,
            maxLines = 1,
        )
    }
}

/**
 * Stylized layered poster artwork used for cards and detail hero sections until real posters exist.
 */
@Composable
fun StylizedPosterArtwork(
    anime: Media,
    modifier: Modifier = Modifier,
    showMonogram: Boolean = true,
) {
    val initials = remember(anime.title) {
        anime.title
            .split(" ", "'")
            .filter { it.length > 2 }
            .take(2)
            .joinToString("") { it.first().uppercase() }
            .ifEmpty { anime.title.take(2).uppercase() }
    }

    Box(
        modifier = modifier.background(anime.accentColor),
    ) {
        Box(
            modifier = Modifier
                .size(130.dp)
                .align(Alignment.TopEnd)
                .offset(x = 34.dp, y = (-28).dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f)),
        )
        Box(
            modifier = Modifier
                .size(92.dp)
                .align(Alignment.BottomStart)
                .offset(x = (-24).dp, y = 24.dp)
                .clip(CircleShape)
                .background(Color.Black.copy(alpha = 0.25f)),
        )
        if (showMonogram) {
            Text(
                text = initials,
                fontSize = 36.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White.copy(alpha = 0.22f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(14.dp),
            )
        }
    }
}

@Composable
fun AnimeArtwork(
    anime: Media,
    modifier: Modifier = Modifier,
) {
    var imageLoadFailed by remember(anime.id, anime.posterUrl) { mutableStateOf(false) }
    var imageLoading by remember(anime.id, anime.posterUrl) {
        mutableStateOf(!anime.posterUrl.isNullOrBlank())
    }
    Box(modifier = modifier) {
        ArtworkNotFound(
            label = "Affiche introuvable",
            modifier = Modifier.fillMaxSize(),
        )
        if (imageLoading) {
            ArtworkLoadingPlaceholder(Modifier.fillMaxSize())
        }
        val posterUrl = anime.posterUrl
        if (!posterUrl.isNullOrBlank() && !imageLoadFailed) {
            AsyncImage(
                model = posterUrl,
                contentDescription = "Affiche de ${anime.title}",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { imageLoading = false },
                onError = {
                    imageLoading = false
                    imageLoadFailed = true
                },
            )
        }
    }
}

@Composable
fun ArtworkNotFound(
    label: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(DarkFlixSurfaceVariant)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.size(30.dp)) {
            val iconColor = DarkFlixTextMuted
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
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 11.sp),
            color = DarkFlixTextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Streaming-style poster card with clear focus feedback.
 */
@Composable
fun AnimePosterCard(
    anime: Media,
    onClick: () -> Unit,
    onFocused: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    statusLabel: String? = null,
) {
    var isFocused by remember { mutableStateOf(false) }
    val footerBg = if (isFocused) DarkFlixSurfaceVariant else DarkFlixSurface

    Card(
        onClick = onClick,
        modifier = modifier
            .width(170.dp)
            .height(258.dp)
            .onFocusChanged { state ->
                isFocused = state.isFocused
                if (state.isFocused) {
                    onFocused?.invoke()
                }
            },
        shape = CardDefaults.shape(shape = RoundedCornerShape(14.dp)),
        colors = CardDefaults.colors(
            containerColor = footerBg,
            focusedContainerColor = DarkFlixSurfaceVariant,
        ),
        scale = CardDefaults.scale(focusedScale = 1.015f),
        border = CardDefaults.border(
            border = Border(
                border = BorderStroke(1.dp, DarkFlixSubtleBorder.copy(alpha = 0.6f)),
                shape = RoundedCornerShape(14.dp),
            ),
            focusedBorder = Border(
                border = BorderStroke(2.5.dp, DarkFlixFocusBorder),
                shape = RoundedCornerShape(14.dp),
            ),
        ),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
            ) {
                AnimeArtwork(
                    anime = anime,
                    modifier = Modifier.fillMaxSize(),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(84.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                            ),
                        ),
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(10.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.58f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = statusLabel ?: if (anime.seasons.isNotEmpty()) {
                            "${anime.seasons.size} saisons"
                        } else {
                            "Anime"
                        },
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = anime.genres.firstOrNull().orEmpty(),
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = Color.White.copy(alpha = 0.92f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(footerBg)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = anime.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 15.sp, lineHeight = 18.sp),
                    color = DarkFlixTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
