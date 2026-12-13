package com.darkflix.tv.ui.episodes

import com.darkflix.tv.ui.components.accentColor
import com.darkflix.tv.ui.components.badgeLabel
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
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
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import com.darkflix.tv.ui.components.ArtworkLoadingPlaceholder
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.ui.components.ArtworkNotFound
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.components.TvScreenHeader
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

@Composable
fun EpisodesScreen(
    anime: Media?,
    initialSeasonId: String?,
    onBack: () -> Unit,
    onEpisodeSelected: (seasonId: String, episodeId: String) -> Unit,
    onLoadSeason: suspend (Season) -> Unit = {},
) {
    if (anime == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(DarkFlixBackground)
                .padding(horizontal = 48.dp, vertical = 28.dp),
        ) {
            TvScreenHeader(title = "Épisodes", onBack = onBack)
            Spacer(modifier = Modifier.height(20.dp))
            Text(text = "Anime introuvable.", color = DarkFlixTextSecondary)
        }
        return
    }

    var selectedSeasonId by remember(anime.id, initialSeasonId) {
        mutableStateOf(
            initialSeasonId?.takeIf { id -> anime.seasons.any { it.id == id } }
                ?: anime.seasons.firstOrNull()?.id.orEmpty(),
        )
    }
    val selectedSeason = anime.seasons.firstOrNull { it.id == selectedSeasonId }
    var isLoadingSeason by remember(selectedSeasonId) { mutableStateOf(false) }
    var seasonLoadError by remember(selectedSeasonId) { mutableStateOf(false) }
    var loadAttempt by remember(selectedSeasonId) { mutableIntStateOf(0) }

    LaunchedEffect(selectedSeasonId, selectedSeason?.sourceUrl, loadAttempt) {
        val season = anime.seasons.firstOrNull { it.id == selectedSeasonId }
        if (season != null && season.episodes.isEmpty() && season.sourceUrl != null) {
            isLoadingSeason = true
            seasonLoadError = false
            try {
                onLoadSeason(season)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                seasonLoadError = true
            } finally {
                isLoadingSeason = false
            }
        }
    }
    LaunchedEffect(selectedSeason?.episodes?.size) {
        if (!selectedSeason?.episodes.isNullOrEmpty()) {
            isLoadingSeason = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 48.dp, vertical = 28.dp),
        ) {
            TvScreenHeader(
                title = anime.title,
                subtitle = selectedSeason?.let {
                    "${it.title} · ${it.language} · ${if (it.episodes.isEmpty() && isLoadingSeason) "Chargement…" else "${it.episodes.size} épisodes"}"
                },
                onBack = onBack,
            )

            Spacer(modifier = Modifier.height(20.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(anime.seasons, key = { it.id }) { season ->
                    val selected = season.id == selectedSeasonId
                    val bgColor = if (selected) DarkFlixPrimaryContainer else DarkFlixSurfaceElevated
                    Button(
                        onClick = { selectedSeasonId = season.id },
                        shape = ButtonDefaults.shape(shape = RoundedCornerShape(10.dp)),
                        colors = ButtonDefaults.colors(
                            containerColor = bgColor,
                            contentColor = DarkFlixTextPrimary,
                            focusedContainerColor = DarkFlixPrimary,
                            focusedContentColor = DarkFlixBackground,
                        ),
                        border = ButtonDefaults.border(
                            focusedBorder = Border(
                                border = BorderStroke(2.dp, DarkFlixFocusBorder),
                                shape = RoundedCornerShape(10.dp),
                            ),
                        ),
                    ) {
                        Text(
                            text = if (season.contentType == "Série") {
                                "${season.title} · ${season.language}"
                            } else {
                                "${season.title} · ${season.language}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            val episodes = selectedSeason?.episodes.orEmpty()
            if (isLoadingSeason && episodes.isEmpty()) {
                DarkFlixLoadingIndicator(
                    label = "Chargement des épisodes…",
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (seasonLoadError && episodes.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Impossible de charger les épisodes.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = DarkFlixTextSecondary,
                    )
                    Button(
                        onClick = { loadAttempt++ },
                        colors = ButtonDefaults.colors(
                            containerColor = DarkFlixPrimary,
                            contentColor = DarkFlixTextPrimary,
                            focusedContainerColor = DarkFlixFocusBorder,
                            focusedContentColor = DarkFlixBackground,
                        ),
                    ) {
                        Text("Réessayer")
                    }
                }
            } else if (episodes.isEmpty()) {
                Text(
                    text = if (selectedSeason == null) {
                        "Aucune saison disponible pour cet anime."
                    } else {
                        "Aucun épisode disponible pour cette saison."
                    },
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkFlixTextSecondary,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(start = 4.dp, top = 4.dp, end = 4.dp, bottom = 28.dp),
                ) {
                    items(episodes, key = { it.id }) { episode ->
                    Card(
                        onClick = {
                            if (selectedSeason != null) {
                                onEpisodeSelected(selectedSeason.id, episode.id)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = CardDefaults.shape(shape = RoundedCornerShape(14.dp)),
                        colors = CardDefaults.colors(
                            containerColor = DarkFlixSurface,
                            focusedContainerColor = DarkFlixSurfaceVariant,
                        ),
                        scale = CardDefaults.scale(focusedScale = 1.01f),
                        border = CardDefaults.border(
                            border = Border(
                                border = BorderStroke(1.dp, DarkFlixSubtleBorder.copy(alpha = 0.5f)),
                                shape = RoundedCornerShape(14.dp),
                            ),
                            focusedBorder = Border(
                                border = BorderStroke(2.5.dp, DarkFlixFocusBorder),
                                shape = RoundedCornerShape(14.dp),
                            ),
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            val thumbnailUrls = remember(episode.posterUrl, episode.fallbackPosterUrls) {
                                (listOfNotNull(episode.posterUrl) + episode.fallbackPosterUrls)
                                    .filter { it.startsWith("https://") }
                                    .distinct()
                            }
                            var thumbnailIndex by remember(episode.id, thumbnailUrls) {
                                mutableIntStateOf(0)
                            }
                            var thumbnailLoading by remember(episode.id, thumbnailUrls) {
                                mutableStateOf(thumbnailUrls.isNotEmpty())
                            }
                            var thumbnailVisible by remember(episode.id, thumbnailUrls) {
                                mutableStateOf(false)
                            }
                            Box(
                                modifier = Modifier
                                    .width(152.dp)
                                    .height(86.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(anime.accentColor.copy(alpha = 0.38f)),
                            ) {
                                ArtworkNotFound(
                                    label = "Miniature introuvable",
                                    modifier = Modifier.fillMaxSize(),
                                )
                                if (thumbnailLoading) {
                                    ArtworkLoadingPlaceholder(Modifier.fillMaxSize())
                                }
                                val posterUrl = thumbnailUrls.getOrNull(thumbnailIndex)
                                if (posterUrl != null) {
                                    AsyncImage(
                                        model = posterUrl,
                                        contentDescription = "Image de l’épisode ${episode.number}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                        onSuccess = {
                                            thumbnailLoading = false
                                            thumbnailVisible = true
                                        },
                                        onError = {
                                            thumbnailVisible = false
                                            if (thumbnailIndex + 1 < thumbnailUrls.size) {
                                                thumbnailIndex++
                                                thumbnailLoading = true
                                            } else {
                                                thumbnailLoading = false
                                            }
                                        },
                                    )
                                }
                                if (thumbnailVisible) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(
                                                        Color.Transparent,
                                                        Color.Black.copy(alpha = 0.58f),
                                                    ),
                                                ),
                                            ),
                                    )
                                }
                                Text(
                                    text = "EP ${episode.number}",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Medium,
                                    ),
                                    color = Color.White,
                                    modifier = Modifier
                                        .align(Alignment.BottomStart)
                                        .padding(10.dp),
                                )
                                episode.durationMinutes?.let { duration ->
                                    Text(
                                        text = "$duration min",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.sp),
                                        color = Color.White.copy(alpha = 0.9f),
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp),
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = "Épisode ${episode.number} — ${episode.title}",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = DarkFlixTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (episode.summary.isNotBlank()) {
                                    Text(
                                        text = episode.summary,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = DarkFlixTextMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(DarkFlixPrimaryContainer.copy(alpha = 0.65f))
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    text = "Lecteurs →",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = DarkFlixTextPrimary,
                                )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
