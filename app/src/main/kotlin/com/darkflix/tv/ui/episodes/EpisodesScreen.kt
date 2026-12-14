package com.darkflix.tv.ui.episodes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DarkFlixChip
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusedMessage
import com.darkflix.tv.ui.components.InlineError
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.WatchProgressBar
import com.darkflix.tv.ui.components.episodeThumbnailUrls
import com.darkflix.tv.ui.components.progressFor
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.theme.DarkFlixBackground
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixSuccess
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary
import androidx.compose.runtime.withFrameNanos

/**
 * Seasons as tabs and the episodes of the selected season, loaded on demand. The focus starts on the
 * next episode to watch; selecting an episode opens the source picker.
 */
@Composable
fun EpisodesScreen(
    viewModel: EpisodesViewModel,
    onBack: () -> Unit,
    onPlayEpisode: (seasonId: String, episodeId: String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DarkFlixBackground),
    ) {
        EpisodesBody(state, viewModel, onBack, onPlayEpisode)
    }
}

@Composable
private fun EpisodesBody(
    state: EpisodesUiState,
    viewModel: EpisodesViewModel,
    onBack: () -> Unit,
    onPlayEpisode: (seasonId: String, episodeId: String) -> Unit,
) {
    when (val media = state.media) {
        UiState.Loading -> LoadingScreen("Chargement des épisodes…")
        is UiState.Error -> FocusedMessage(
            title = "Épisodes indisponibles",
            message = media.message,
            actionLabel = "Réessayer",
            onAction = viewModel::reload,
            secondaryLabel = "Retour",
            onSecondary = onBack,
        )
        UiState.Empty -> FocusedMessage(
            title = "Aucune saison",
            message = "Les sources activées ne proposent aucune saison pour ce titre.",
            actionLabel = "Retour",
            onAction = onBack,
        )
        is UiState.Content -> EpisodesContent(
            media = media.data,
            state = state,
            onSelectSeason = viewModel::selectSeason,
            onRetry = viewModel::retrySeason,
            onPlayEpisode = onPlayEpisode,
        )
    }
}

@Composable
private fun EpisodesContent(
    media: Media,
    state: EpisodesUiState,
    onSelectSeason: (String) -> Unit,
    onRetry: () -> Unit,
    onPlayEpisode: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = DarkFlixSpacing.ScreenVertical),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        TvScreenHeader(
            title = media.title,
            subtitle = state.selectedSeason?.let { seasonLabel(it) },
            modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        )
        if (state.seasons.size > 1) {
            LazyRow(
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.seasons, key = { it.id }) { season ->
                    DarkFlixChip(
                        text = seasonLabel(season),
                        selected = season.id == state.selectedSeasonId,
                        onClick = { onSelectSeason(season.id) },
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            when (val episodes = state.selectedEpisodes) {
                UiState.Loading -> LoadingScreen("Chargement de la saison…")
                is UiState.Error -> Column(modifier = Modifier.padding(top = 12.dp)) {
                    InlineError(message = episodes.message, onRetry = onRetry)
                }
                UiState.Empty -> Text(
                    text = "Aucun épisode disponible pour cette saison.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = DarkFlixTextSecondary,
                    modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
                )
                is UiState.Content -> EpisodeList(
                    media = media,
                    season = state.selectedSeason,
                    episodes = episodes.data,
                    progress = state.progress,
                    focusEpisodeId = state.nextEpisodeId,
                    onPlay = { episode -> state.selectedSeasonId?.let { onPlayEpisode(it, episode.id) } },
                )
            }
        }
    }
}

@Composable
private fun EpisodeList(
    media: Media,
    season: Season?,
    episodes: List<Episode>,
    progress: List<WatchProgress>,
    focusEpisodeId: String?,
    onPlay: (Episode) -> Unit,
) {
    val listState = rememberLazyListState()
    val initialFocus = remember(season?.id) { FocusRequester() }
    val focusIndex = episodes.indexOfFirst { it.id == focusEpisodeId }.coerceAtLeast(0)

    // Initial focus on the next episode to watch (once per season), not on the season tabs.
    LaunchedEffect(season?.id) {
        listState.scrollToItem(focusIndex)
        repeat(FOCUS_RETRY_FRAMES) {
            if (initialFocus.requestFocusSafely()) return@LaunchedEffect
            withFrameNanos { }
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .focusRestorer(),
        contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(episodes.size, key = { episodes[it].id }) { index ->
            val episode = episodes[index]
            EpisodeRow(
                episode = episode,
                thumbnails = episodeThumbnailUrls(episode, season, media),
                progress = progressFor(episode, season, progress),
                onClick = { onPlay(episode) },
                modifier = if (index == focusIndex) Modifier.focusRequester(initialFocus) else Modifier,
            )
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: Episode,
    thumbnails: List<String>,
    progress: WatchProgress?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        focusedScale = DarkFlixFocus.ListItemScale,
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(DarkFlixSizes.EpisodeThumbWidth)
                    .height(DarkFlixSizes.EpisodeThumbHeight)
                    .clip(DarkFlixShapes.Card),
            ) {
                FallbackImage(
                    urls = thumbnails,
                    contentDescription = null,
                    fallbackLabel = "Épisode ${episode.number}",
                    modifier = Modifier.fillMaxSize(),
                )
                if (progress?.completed == true) {
                    DarkFlixBadge(
                        text = "Vu",
                        containerColor = DarkFlixSuccess,
                        contentColor = androidx.compose.ui.graphics.Color.Black,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    )
                } else if (progress != null && progress.fraction > 0f) {
                    WatchProgressBar(
                        fraction = progress.fraction,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(8.dp),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = episodeTitle(episode),
                    style = MaterialTheme.typography.titleMedium,
                    color = DarkFlixTextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val details = listOfNotNull(
                    MediaFormat.runtime(episode.durationMinutes),
                    progress?.takeIf { !it.completed && it.positionMs > 0 }?.let { MediaFormat.remaining(it.remainingMs) },
                ).joinToString(" · ")
                if (details.isNotBlank()) {
                    Text(text = details, style = MaterialTheme.typography.labelMedium, color = DarkFlixTextMuted)
                }
                if (episode.summary.isNotBlank()) {
                    Text(
                        text = episode.summary,
                        style = MaterialTheme.typography.bodyMedium,
                        color = DarkFlixTextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** "Saison 2", or the provider's own title when it names the season ("Film", "OAV"...). */
internal fun seasonLabel(season: Season): String =
    season.title.takeIf { it.isNotBlank() } ?: if (season.number == 0) "Épisodes spéciaux" else "Saison ${season.number}"

/** "5. Le retour" or "Épisode 5" when the episode has no real title. */
internal fun episodeTitle(episode: Episode): String {
    val title = episode.title.trim()
    val generic = title.isEmpty() || title.equals("Épisode ${episode.number}", ignoreCase = true) ||
        title.equals("Episode ${episode.number}", ignoreCase = true)
    return if (generic) "Épisode ${episode.number}" else "${episode.number}. $title"
}

private const val FOCUS_RETRY_FRAMES = 10
