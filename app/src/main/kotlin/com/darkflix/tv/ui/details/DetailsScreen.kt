package com.darkflix.tv.ui.details

import com.darkflix.tv.core.AppStrings
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import com.darkflix.tv.core.Texts
import com.darkflix.tv.ui.components.alignToViewportTop
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DownloadIcon
import com.darkflix.tv.ui.components.DownloadQualityDialog
import com.darkflix.tv.ui.components.Eclipse
import com.darkflix.tv.ui.components.downloadStatusLabel
import com.darkflix.tv.download.DownloadStatus
import kotlin.math.roundToInt
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FocusedMessage
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.LongTextDialog
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.components.SectionHeader
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.backdropUrls
import com.darkflix.tv.ui.components.episodeThumbnailUrls
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.isLoadableImageUrl
import com.darkflix.tv.ui.components.isPlayableDirectly
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.episodes.EpisodesViewModel
import com.darkflix.tv.ui.theme.Void
import com.darkflix.tv.ui.theme.DarkFlixEyebrowStyle
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixLogoStyle
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.OnEmber

/**
 * Details of a title: brand/back row, supported metadata and actions, then available episodes.
 * Everything sits in a LazyColumn so every row is reachable with the D-pad.
 */
@Composable
fun DetailsScreen(
    viewModel: DetailsViewModel,
    onBack: () -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onOpenEpisodes: (seasonId: String?) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // Outside any branch: the dialogs must survive recompositions of the content.
    var synopsisOpen by rememberSaveable { mutableStateOf(false) }

    when (val media = state.media) {
        UiState.Loading -> LoadingScreen(stringResource(R.string.details_loading))
        is UiState.Error -> FocusedMessage(
            title = stringResource(R.string.details_unavailable),
            message = media.message,
            actionLabel = stringResource(R.string.retry),
            onAction = viewModel::reload,
            secondaryLabel = stringResource(R.string.back),
            onSecondary = onBack,
        )
        UiState.Empty -> FocusedMessage(
            title = stringResource(R.string.details_unavailable),
            message = stringResource(R.string.details_no_info),
            actionLabel = stringResource(R.string.back),
            onAction = onBack,
        )
        is UiState.Content -> DetailsContent(
            media = media.data,
            state = state,
            onBack = onBack,
            onPlay = onPlay,
            onToggleFavorite = viewModel::toggleFavorite,
            onOpenEpisodes = onOpenEpisodes,
            onOpenSynopsis = { synopsisOpen = true },
            onDownload = viewModel::prepareDownload,
        )
    }

    val shown = (state.media as? UiState.Content)?.data
    if (synopsisOpen && shown != null) {
        LongTextDialog(title = shown.title, text = shown.synopsis, onDismiss = { synopsisOpen = false })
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
private fun DetailsContent(
    media: Media,
    state: DetailsUiState,
    onBack: () -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEpisodes: (String?) -> Unit,
    onOpenSynopsis: () -> Unit,
    onDownload: () -> Unit,
) {
    val focus = rememberFocusMemory()
    LaunchedEffect(Unit) { focus.restore() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Void),
    ) {
        DetailsBackdrop(media)
        val density = LocalDensity.current
        val viewportHeightPx = with(density) { maxHeight.toPx() }
        val detailsTop = if (LocalFormFactor.current == FormFactor.PHONE) 12.dp else DETAILS_TOP_PADDING
        val topPaddingPx = with(density) { detailsTop.toPx() }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = detailsTop, bottom = 64.dp),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
        ) {
            item(key = "header") {
                DetailsHeader(
                    modifier = Modifier.alignToViewportTop(viewportHeightPx, topPaddingPx),
                    media = media,
                    state = state,
                    focus = focus,
                    onBack = onBack,
                    onPlay = onPlay,
                    onToggleFavorite = onToggleFavorite,
                    onOpenEpisodes = onOpenEpisodes,
                    onOpenSynopsis = onOpenSynopsis,
                    onDownload = onDownload,
                )
            }
            if (!media.isPlayableDirectly && media.seasons.isNotEmpty()) {
                item(key = "episodes") {
                    EpisodesRow(
                        media = media,
                        progress = state.progress,
                        focus = focus,
                        onOpenEpisodes = onOpenEpisodes,
                        onPlay = onPlay,
                    )
                }
            }
            if (media.cast.isNotEmpty()) {
                item(key = "cast") { CastRow(media.cast, focus) }
            }
            if (state.sourceNames.isNotEmpty()) {
                item(key = "sources") { SourcesLine(state.sourceNames) }
            }
        }
    }
}

private val DETAILS_TOP_PADDING = 72.dp

@Composable
private fun DetailsBackdrop(media: Media) {
    Box(modifier = Modifier.fillMaxSize()) {
        val urls = backdropUrls(media)
        if (urls.isNotEmpty()) {
            FallbackImage(urls = urls, contentDescription = null, fallbackLabel = "", modifier = Modifier.fillMaxSize())
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0f to Void,
                        0.55f to Void.copy(alpha = 0.75f),
                        1f to Void.copy(alpha = 0.25f),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(0.4f to Void.copy(alpha = 0f), 1f to Void)),
        )
    }
}

@Composable
private fun DetailsHeader(
    modifier: Modifier,
    media: Media,
    state: DetailsUiState,
    focus: FocusMemory,
    onBack: () -> Unit,
    onPlay: (PlayTarget) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEpisodes: (String?) -> Unit,
    onOpenSynopsis: () -> Unit,
    onDownload: () -> Unit,
) {
    var backFocused by remember { mutableStateOf(false) }
    val phone = LocalFormFactor.current == FormFactor.PHONE

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            DarkFlixCard(
                onClick = onBack,
                modifier = Modifier
                    .size(if (phone) 40.dp else 32.dp)
                    .onFocusChanged { backFocused = it.isFocused }
                    .focusMemory(focus, "back"),
                shape = CircleShape,
                focusedScale = 1f,
                containerColor = Glass08,
                focusedContainerColor = Ember,
                baseRingWidth = 0.dp,
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        tint = if (backFocused) OnEmber else Bone,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Eclipse(Modifier.size(16.dp))
            Text(text = "DARKFLIX", style = DarkFlixLogoStyle, color = Bone, maxLines = 1)
        }
        Column(
            modifier = Modifier.fillMaxWidth(if (phone) 1f else 0.72f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = mediaEyebrow(media),
                style = DarkFlixEyebrowStyle,
                color = Ember,
                maxLines = 1,
            )
            Text(
                text = media.title.uppercase(),
                style = if (phone) {
                    MaterialTheme.typography.displayMedium.copy(fontSize = 30.sp, lineHeight = 32.sp)
                } else {
                    MaterialTheme.typography.displayMedium
                },
                color = Bone,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(text = MediaFormat.metadataLine(media), style = MaterialTheme.typography.labelLarge, color = BoneSoft)
            if (media.genres.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(media.genres.distinct(), key = { it }) { genre ->
                        Text(
                            text = genre,
                            style = MaterialTheme.typography.labelMedium,
                            color = BoneSoft,
                            modifier = Modifier
                                .clip(DarkFlixShapes.Pill)
                                .background(Glass08)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (media.synopsis.isNotBlank()) {
                Synopsis(media.synopsis, focus, onOpenSynopsis)
            }
            ActionsRow(media, state, focus, onPlay, onToggleFavorite, onOpenEpisodes, onDownload)
            StatusLine(state)
            DownloadStatusLine(state)
        }
    }
}

/** Three lines of synopsis; when the text is cut, it takes the focus and OK opens it whole. */
@Composable
private fun Synopsis(text: String, focus: FocusMemory, onOpen: () -> Unit) {
    var truncated by remember(text) { mutableStateOf(false) }
    val body: @Composable (Modifier) -> Unit = { modifier ->
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            color = BoneSoft,
            maxLines = SYNOPSIS_LINES,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.hasVisualOverflow) truncated = true },
            modifier = modifier,
        )
    }
    if (truncated) {
        DarkFlixCard(
            onClick = onOpen,
            // The inner padding is pulled back so the text stays aligned with the rest of the column.
            modifier = Modifier.offset(x = (-8).dp).focusMemory(focus, "synopsis"),
            focusedScale = 1f,
            containerColor = Color.Transparent,
            baseRingWidth = 0.dp,
        ) {
            body(Modifier.padding(8.dp))
        }
    } else {
        body(Modifier)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ActionsRow(
    media: Media,
    state: DetailsUiState,
    focus: FocusMemory,
    onPlay: (PlayTarget) -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenEpisodes: (String?) -> Unit,
    onDownload: () -> Unit,
) {
    val action = state.playAction ?: return
    // Wraps: on a phone held upright the four actions do not fit on one line.
    FlowRow(
        modifier = Modifier.padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DarkFlixButton(
            text = action.label,
            onClick = { onPlay(action.target) },
            icon = Icons.Filled.PlayArrow,
            style = DarkFlixButtonStyle.Primary,
            modifier = Modifier.focusMemory(focus, "play", isDefault = true),
        )
        DarkFlixButton(
            text = stringResource(if (state.isFavorite) R.string.in_my_list else R.string.my_list),
            onClick = onToggleFavorite,
            icon = if (state.isFavorite) Icons.Filled.Check else Icons.Filled.Add,
            modifier = Modifier.focusMemory(focus, "favorite"),
        )
        if (!media.isPlayableDirectly) {
            DarkFlixButton(
                text = stringResource(R.string.episodes),
                onClick = { onOpenEpisodes(null) },
                icon = Icons.AutoMirrored.Filled.List,
                modifier = Modifier.focusMemory(focus, "episodes"),
            )
        }
        if (media.isPlayableDirectly) {
            DarkFlixButton(
                text = stringResource(R.string.download),
                onClick = onDownload,
                icon = DownloadIcon,
                modifier = Modifier.focusMemory(focus, "download"),
            )
        }
        if (media.isPlayableDirectly && state.sourceNames.isNotEmpty()) {
            DarkFlixButton(
                text = stringResource(R.string.sources),
                onClick = { onPlay(PlayTarget.Sources(media.id)) },
                icon = Icons.Filled.Info,
                modifier = Modifier.focusMemory(focus, "sources"),
            )
        }
    }
}

/** Offline copy of a film: its state (queued, downloading with percent, completed, failed) and feedback. */
@Composable
private fun DownloadStatusLine(state: DetailsUiState) {
    val download = state.download
    val message = state.downloadMessage
    if (download == null && message == null) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (download != null) {
            val label = downloadStatusLabel(download.status)
            val quality = download.qualityLabel?.let { " · $it" }.orEmpty()
            val percent = if (download.status == DownloadStatus.DOWNLOADING) {
                " · " + stringResource(R.string.download_progress_percent, download.percent)
            } else {
                ""
            }
            Text(text = label + quality + percent, style = MaterialTheme.typography.labelMedium, color = Mist)
            if (download.status == DownloadStatus.FAILED) {
                Text(
                    text = download.errorMessage ?: stringResource(R.string.download_failed_generic),
                    style = MaterialTheme.typography.labelMedium,
                    color = Mist,
                )
            }
        }
        if (message != null) {
            Text(text = message, style = MaterialTheme.typography.labelMedium, color = Mist)
        }
    }
}

@Composable
private fun StatusLine(state: DetailsUiState) {
    when {
        state.refreshing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DarkFlixLoadingIndicator(modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.details_updating), style = MaterialTheme.typography.labelMedium, color = Mist)
        }
        state.metadataNote != null ->
            Text(state.metadataNote.orEmpty(), style = MaterialTheme.typography.labelMedium, color = Mist)
    }
}

@Composable
private fun EpisodesRow(
    media: Media,
    progress: List<WatchProgress>,
    focus: FocusMemory,
    onOpenEpisodes: (String?) -> Unit,
    onPlay: (PlayTarget) -> Unit,
) {
    // Only the user's explicit choice is saved: the progress may arrive after the first composition.
    var chosenSeasonId by rememberSaveable(media.id) { mutableStateOf<String?>(null) }
    val latest = progress.filter { it.episodeNumber != null }.maxByOrNull { it.updatedAt }
    val selected = media.seasons.firstOrNull { it.id == chosenSeasonId }
        ?: latest?.let { watched ->
            media.seasons.firstOrNull { it.id == watched.seasonId }
                ?: media.seasons.firstOrNull { it.number == watched.seasonNumber }
        }
        ?: EpisodesViewModel.defaultSeason(media.seasons)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(stringResource(R.string.episodes))
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(media.seasons, key = { it.id }) { season ->
                var focused by remember(season.id) { mutableStateOf(false) }
                DarkFlixCard(
                    onClick = {
                        if (season.episodes.isEmpty()) onOpenEpisodes(season.id) else chosenSeasonId = season.id
                    },
                    modifier = Modifier
                        .onFocusChanged { focused = it.isFocused }
                        .focusMemory(focus, "season:${season.id}"),
                    shape = DarkFlixShapes.Pill,
                    focusedScale = 1f,
                    containerColor = if (season.id == selected.id) Bone else Glass08,
                    focusedContainerColor = Ember,
                    baseRingWidth = 0.dp,
                ) {
                    Text(
                        text = season.title.ifBlank { stringResource(R.string.season_number, season.number) },
                        style = MaterialTheme.typography.labelMedium,
                        color = when {
                            focused -> OnEmber
                            season.id == selected.id -> Void
                            else -> Mist
                        },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        maxLines = 1,
                    )
                }
            }
        }
        if (selected.episodes.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.focusRestorer(),
                contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            ) {
                items(selected.episodes, key = { it.id }) { episode ->
                    DetailEpisodeCard(
                        media = media,
                        season = selected,
                        episode = episode,
                        focus = focus,
                        onClick = { onPlay(PlayTarget.Sources(media.id, selected.id, episode.id)) },
                    )
                }
            }
        } else {
            DarkFlixButton(
                text = stringResource(R.string.details_see_episodes),
                onClick = { onOpenEpisodes(selected.id) },
                modifier = Modifier
                    .padding(horizontal = DarkFlixSpacing.ScreenHorizontal)
                    .focusMemory(focus, "open-episodes"),
            )
        }
    }
}

@Composable
private fun DetailEpisodeCard(
    media: Media,
    season: Season,
    episode: Episode,
    focus: FocusMemory,
    onClick: () -> Unit,
) {
    DarkFlixCard(
        onClick = onClick,
        modifier = Modifier
            .width(220.dp)
            .focusMemory(focus, "episode:${episode.id}"),
        focusedScale = DarkFlixFocus.CardScale,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FallbackImage(
                urls = episodeThumbnailUrls(episode, season, media),
                contentDescription = null,
                fallbackLabel = stringResource(R.string.episode_number, episode.number),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(124.dp)
                    .clip(DarkFlixShapes.Card),
            )
            Text(
                text = stringResource(R.string.episode_short, episode.number) + " · " +
                    episode.title.ifBlank { stringResource(R.string.episode_number, episode.number) },
                style = MaterialTheme.typography.titleMedium,
                color = Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CastRow(cast: List<CastMember>, focus: FocusMemory) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(stringResource(R.string.details_cast))
        LazyRow(
            modifier = Modifier.focusRestorer(),
            contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
        ) {
            items(cast.take(MAX_CAST).withIndex().toList(), key = { it.index }) { (index, member) ->
                // Focusable so the D-pad can scroll the row; there is no person screen.
                DarkFlixCard(
                    onClick = {},
                    modifier = Modifier
                        .width(CAST_CARD_WIDTH)
                        .focusMemory(focus, "cast:$index"),
                    focusedScale = DarkFlixFocus.ChipScale,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FallbackImage(
                            urls = listOfNotNull(member.photoUrl).filter(::isLoadableImageUrl),
                            contentDescription = member.name,
                            fallbackLabel = "",
                            modifier = Modifier
                                .size(DarkFlixSizes.CastPhoto)
                                .clip(CircleShape),
                        )
                        Text(
                            text = member.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = Bone,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = member.role.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = Mist,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SourcesLine(names: List<String>) {
    Row(
        modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.details_sources_label), style = MaterialTheme.typography.labelLarge, color = BoneSoft)
        names.forEach { DarkFlixBadge(it) }
    }
}

private fun mediaEyebrow(media: Media): String {
    return when {
        media.type == MediaType.ANIME ->
            AppStrings.get(if (media.isPlayableDirectly) Texts.eyebrow_film_anime else Texts.eyebrow_series_anime)
        media.isPlayableDirectly -> AppStrings.get(Texts.eyebrow_film)
        else -> AppStrings.get(Texts.eyebrow_type, media.type.label.uppercase())
    }
}

private const val SYNOPSIS_LINES = 3
private const val MAX_CAST = 20
private val CAST_CARD_WIDTH = 150.dp
