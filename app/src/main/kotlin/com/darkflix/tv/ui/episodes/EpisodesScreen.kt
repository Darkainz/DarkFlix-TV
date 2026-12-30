package com.darkflix.tv.ui.episodes

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DownloadPercentBadge
import com.darkflix.tv.ui.components.DownloadQualityDialog
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.downloadStatusLabel
import kotlin.math.roundToInt
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FocusedMessage
import com.darkflix.tv.ui.components.InlineError
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.TvScreenHeader
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.WatchProgressBar
import com.darkflix.tv.ui.components.episodeThumbnailUrls
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.progressFor
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.Void
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Success
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber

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
            .background(Void),
    ) {
        EpisodesBody(
            state = state,
            viewModel = viewModel,
            onBack = onBack,
            onPlayEpisode = onPlayEpisode,
            onDownloadSeason = viewModel::requestSeasonDownload,
            onDownloadSelected = viewModel::requestSelectedDownload,
        )
    }
    state.downloadDialog?.let { dialog ->
        DownloadQualityDialog(
            state = dialog,
            onLanguage = viewModel::selectDownloadLanguage,
            onSelect = viewModel::confirmDownload,
            onDismiss = viewModel::dismissDownloadDialog,
        )
    }
}

@Composable
private fun EpisodesBody(
    state: EpisodesUiState,
    viewModel: EpisodesViewModel,
    onBack: () -> Unit,
    onPlayEpisode: (seasonId: String, episodeId: String) -> Unit,
    onDownloadSeason: () -> Unit,
    onDownloadSelected: () -> Unit,
) {
    when (val media = state.media) {
        UiState.Loading -> LoadingScreen(stringResource(R.string.episodes_loading))
        is UiState.Error -> FocusedMessage(
            title = stringResource(R.string.episodes_unavailable),
            message = media.message,
            actionLabel = stringResource(R.string.retry),
            onAction = viewModel::reload,
            secondaryLabel = stringResource(R.string.back),
            onSecondary = onBack,
        )
        UiState.Empty -> FocusedMessage(
            title = stringResource(R.string.episodes_no_season),
            message = stringResource(R.string.episodes_no_season_message),
            actionLabel = stringResource(R.string.back),
            onAction = onBack,
        )
        is UiState.Content -> EpisodesContent(
            media = media.data,
            state = state,
            onSelectSeason = viewModel::selectSeason,
            onRetry = viewModel::retrySeason,
            onPlayEpisode = onPlayEpisode,
            onDownloadSeason = onDownloadSeason,
            onDownloadSelected = onDownloadSelected,
            onToggleSelectionMode = { viewModel.setSelectionMode(!state.selectionMode) },
            onToggleEpisodeSelection = viewModel::toggleSelection,
            onToggleSelectAll = viewModel::toggleSelectAll,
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
    onDownloadSeason: () -> Unit,
    onDownloadSelected: () -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleEpisodeSelection: (String) -> Unit,
    onToggleSelectAll: () -> Unit,
) {
    // Above the season states, so the last focused card survives loading and back navigation.
    val focus = rememberFocusMemory()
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
        EpisodeDownloadBar(
            state = state,
            onDownloadSeason = onDownloadSeason,
            onDownloadSelected = onDownloadSelected,
            onToggleSelectionMode = onToggleSelectionMode,
            onToggleSelectAll = onToggleSelectAll,
        )
        if (state.seasons.size > 1) {
            LazyRow(
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.seasons, key = { it.id }) { season ->
                    SeasonChip(
                        season = season,
                        selected = season.id == state.selectedSeasonId,
                        onClick = { onSelectSeason(season.id) },
                    )
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            when (val episodes = state.selectedEpisodes) {
                UiState.Loading -> LoadingScreen(stringResource(R.string.season_loading))
                is UiState.Error -> Column(modifier = Modifier.padding(top = 12.dp)) {
                    InlineError(message = episodes.message, onRetry = onRetry)
                }
                UiState.Empty -> Text(
                    text = stringResource(R.string.season_no_episodes),
                    style = MaterialTheme.typography.bodyLarge,
                    color = BoneSoft,
                    modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
                )
                is UiState.Content -> EpisodeGrid(
                    media = media,
                    season = state.selectedSeason,
                    episodes = episodes.data,
                    progress = state.progress,
                    focusEpisodeId = state.nextEpisodeId,
                    focus = focus,
                    downloadFor = state::downloadFor,
                    selectionMode = state.selectionMode,
                    selectedEpisodeIds = state.selectedEpisodeIds,
                    onToggleSelection = onToggleEpisodeSelection,
                    onPlay = { episode -> state.selectedSeasonId?.let { onPlayEpisode(it, episode.id) } },
                )
            }
        }
    }
}

/** "Télécharger la saison" / episode selection controls, and the latest download feedback. */
@Composable
private fun EpisodeDownloadBar(
    state: EpisodesUiState,
    onDownloadSeason: () -> Unit,
    onDownloadSelected: () -> Unit,
    onToggleSelectionMode: () -> Unit,
    onToggleSelectAll: () -> Unit,
) {
    val loaded = state.selectedEpisodes.dataOrNull.orEmpty()
    val hasEpisodes = loaded.isNotEmpty()
    if (!hasEpisodes && state.downloadMessage == null) return
    val phone = LocalFormFactor.current == FormFactor.PHONE
    Column(
        modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasEpisodes) {
            if (state.selectionMode) {
                val allSelected = loaded.all { it.id in state.selectedEpisodeIds }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(DarkFlixShapes.Card)
                        .background(Glass08)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.download_selection_title).uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = Ember,
                        )
                        Text(
                            text = pluralStringResource(
                                R.plurals.download_selected_count,
                                state.selectedCount,
                                state.selectedCount,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = Bone,
                        )
                    }
                    val buttons: @Composable () -> Unit = {
                        DarkFlixButton(
                            text = stringResource(
                                if (allSelected) R.string.download_deselect_all else R.string.download_select_all,
                            ),
                            onClick = onToggleSelectAll,
                            icon = Icons.Filled.Check,
                        )
                        DarkFlixButton(
                            text = stringResource(R.string.download_selected, state.selectedCount),
                            onClick = onDownloadSelected,
                            icon = Icons.Filled.Add,
                            style = if (state.selectedCount > 0) DarkFlixButtonStyle.Primary else DarkFlixButtonStyle.Secondary,
                            enabled = state.selectedCount > 0,
                        )
                        DarkFlixButton(
                            text = stringResource(R.string.download_select_cancel),
                            onClick = onToggleSelectionMode,
                        )
                    }
                    if (phone) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
                    }
                }
            } else {
                val buttons: @Composable () -> Unit = {
                    DarkFlixButton(
                        text = stringResource(R.string.download_season),
                        onClick = onDownloadSeason,
                        icon = Icons.Filled.Add,
                    )
                    DarkFlixButton(
                        text = stringResource(R.string.download_select),
                        onClick = onToggleSelectionMode,
                        icon = Icons.Filled.Check,
                    )
                }
                if (phone) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { buttons() }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { buttons() }
                }
            }
        }
        state.downloadMessage?.let { message ->
            Text(text = message, style = MaterialTheme.typography.labelMedium, color = Mist)
        }
    }
}

@Composable
private fun EpisodeGrid(
    media: Media,
    season: Season?,
    episodes: List<Episode>,
    progress: List<WatchProgress>,
    focusEpisodeId: String?,
    focus: FocusMemory,
    downloadFor: (String) -> DownloadItem?,
    selectionMode: Boolean,
    selectedEpisodeIds: Set<String>,
    onToggleSelection: (String) -> Unit,
    onPlay: (Episode) -> Unit,
) {
    val listState = rememberLazyGridState()
    val focusIndex = episodes.indexOfFirst { it.id == focusEpisodeId }.coerceAtLeast(0)
    val currentEpisodeId = episodes
        .mapNotNull { episode ->
            progressFor(episode, season, progress)
                ?.takeIf { !it.completed }
                ?.let { episode.id to it.updatedAt }
        }
        .maxByOrNull { it.second }
        ?.first

    LaunchedEffect(season?.id) {
        val remembered = episodes.indexOfFirst { "episode:${it.id}" == focus.lastKey }
        listState.scrollToItem(if (remembered >= 0) remembered else focusIndex)
        focus.restore()
    }

    LazyVerticalGrid(
        columns = if (LocalFormFactor.current == FormFactor.PHONE) GridCells.Fixed(1) else GridCells.Fixed(4),
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .focusRestorer(),
        contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = DarkFlixFocus.GridInset),
        horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
        verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
    ) {
        itemsIndexed(episodes, key = { _, episode -> episode.id }) { index, episode ->
            val episodeProgress = progressFor(episode, season, progress)
            EpisodeCard(
                episode = episode,
                thumbnails = episodeThumbnailUrls(episode, season, media),
                progress = episodeProgress,
                isCurrent = episode.id == currentEpisodeId,
                download = downloadFor(episode.id),
                selectionMode = selectionMode,
                selected = episode.id in selectedEpisodeIds,
                onClick = { if (selectionMode) onToggleSelection(episode.id) else onPlay(episode) },
                modifier = Modifier.focusMemory(focus, "episode:${episode.id}", isDefault = index == focusIndex),
            )
        }
    }
}

@Composable
private fun EpisodeCard(
    episode: Episode,
    thumbnails: List<String>,
    progress: WatchProgress?,
    isCurrent: Boolean,
    download: DownloadItem?,
    selectionMode: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phone = LocalFormFactor.current == FormFactor.PHONE
    val thumb: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .width(DarkFlixSizes.EpisodeThumbWidth)
                .height(DarkFlixSizes.EpisodeThumbHeight)
                .clip(DarkFlixShapes.Card),
        ) {
            FallbackImage(
                urls = thumbnails,
                contentDescription = null,
                fallbackLabel = stringResource(R.string.episode_number, episode.number),
                modifier = Modifier.fillMaxSize(),
            )
            if (progress?.completed == true) {
                DarkFlixBadge(
                    text = stringResource(R.string.episode_watched),
                    containerColor = Success,
                    contentColor = Color.Black,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )
            }
            val downloadCompleted = download?.status == DownloadStatus.COMPLETED
            if (download != null) {
                // Compact percentage pill, top-left of the thumbnail: never overlaps "EN COURS" or "Vu".
                DownloadPercentBadge(
                    percent = download.percent,
                    completed = downloadCompleted,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                )
            }
            if (progress != null && progress.completed != true && progress.fraction > 0f) {
                WatchProgressBar(
                    fraction = progress.fraction,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(8.dp),
                )
            }
            if (isCurrent) {
                // "EN COURS" sits top-right when the percent pill is there, and bottom-left when
                // "Vu" already holds the top-right corner.
                val place = when {
                    download == null -> Alignment.TopStart
                    downloadCompleted -> Alignment.BottomStart
                    else -> Alignment.TopEnd
                }
                DarkFlixBadge(
                    text = stringResource(R.string.episode_in_progress),
                    containerColor = Ember,
                    contentColor = OnEmber,
                    modifier = Modifier
                        .align(place)
                        .padding(6.dp),
                )
            }
            if (selectionMode) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(if (selected) Ember else Color.Black.copy(alpha = 0.55f))
                        .border(1.5.dp, if (selected) Ember else Bone.copy(alpha = 0.75f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (selected) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = stringResource(R.string.download_select),
                            tint = OnEmber,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
    val texts: @Composable (Modifier) -> Unit = { textModifier ->
        Column(modifier = textModifier, verticalArrangement = Arrangement.spacedBy(if (phone) 4.dp else 8.dp)) {
            Text(
                text = stringResource(R.string.episode_short, episode.number),
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                color = Ember,
                maxLines = 1,
            )
            Text(
                text = episodeTitle(episode),
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 15.sp),
                color = Bone,
                maxLines = if (phone) 2 else 1,
                overflow = TextOverflow.Ellipsis,
            )
            val details = listOfNotNull(
                MediaFormat.runtime(episode.durationMinutes),
                progress?.takeIf { !it.completed && it.positionMs > 0 }?.let { MediaFormat.remaining(it.remainingMs) },
            ).joinToString(" · ")
            if (details.isNotBlank()) {
                Text(text = details, style = MaterialTheme.typography.labelMedium, color = BoneSoft)
            }
            if (episode.summary.isNotBlank() && !phone) {
                Text(
                    text = episode.summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Mist,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    DarkFlixCard(
        onClick = onClick,
        modifier = if (selectionMode && selected) {
            modifier.fillMaxWidth().border(2.dp, Ember, DarkFlixShapes.Card)
        } else {
            modifier.fillMaxWidth()
        },
        focusedScale = if (phone) 1f else DarkFlixFocus.CardScale,
    ) {
        if (phone) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                thumb()
                texts(Modifier.weight(1f))
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { thumb() }
                texts(Modifier)
            }
        }
    }
}

@Composable
private fun SeasonChip(
    season: Season,
    selected: Boolean,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    DarkFlixCard(
        onClick = onClick,
        modifier = Modifier.onFocusChanged { focused = it.isFocused },
        shape = DarkFlixShapes.Pill,
        focusedScale = 1f,
        containerColor = if (selected) Bone else Glass08,
        focusedContainerColor = Ember,
        baseRingWidth = 0.dp,
    ) {
        Text(
            text = seasonLabel(season),
            style = MaterialTheme.typography.labelMedium,
            color = when {
                focused -> OnEmber
                selected -> Void
                else -> Mist
            },
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
            maxLines = 1,
        )
    }
}
