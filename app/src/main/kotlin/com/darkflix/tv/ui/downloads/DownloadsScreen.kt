package com.darkflix.tv.ui.downloads

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.R
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.ui.components.ConfirmDialog
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DownloadPercentBadge
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.FullScreenMessage
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.WatchProgressBar
import com.darkflix.tv.ui.components.downloadStatusLabel
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Error
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Success
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void

/**
 * Top-level downloads tab with two clearly separated sections: "En cours / File d'attente" on top
 * (active and failed downloads with direct pause / resume / retry / cancel actions) and "Déjà
 * téléchargés" below (titles fully kept on the device, grouped by anime, series or film). Opening a
 * title shows its episodes in order with play, pause, resume, retry and delete.
 */
@Composable
fun DownloadsScreen(
    viewModel: DownloadsViewModel,
    onPlayDownload: (PlaybackRequest) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var selectedTitleId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRemoval by remember { mutableStateOf<DownloadItem?>(null) }
    var pendingTitleRemoval by remember { mutableStateOf<DownloadTitle?>(null) }
    val listFocus = rememberFocusMemory()
    val detailFocus = rememberFocusMemory()
    val titles = state.titles
    val selectedTitle = titles.firstOrNull { it.mediaId == selectedTitleId }

    // A title whose last download was removed goes back to the banners.
    LaunchedEffect(selectedTitleId, titles) {
        if (selectedTitleId != null && titles.none { it.mediaId == selectedTitleId }) selectedTitleId = null
    }
    LaunchedEffect(selectedTitleId) {
        if (selectedTitleId == null) listFocus.restore() else detailFocus.restore()
    }
    BackHandler(enabled = selectedTitle != null) { selectedTitleId = null }

    Box(modifier = Modifier.fillMaxSize()) {
        when (val downloads = state.downloads) {
            UiState.Loading -> LoadingScreen()
            is UiState.Error -> FullScreenMessage(
                title = stringResource(R.string.downloads_title),
                message = downloads.message,
            )
            UiState.Empty -> FullScreenMessage(
                title = stringResource(R.string.downloads_title),
                message = stringResource(R.string.library_empty_downloads),
            )
            is UiState.Content -> when {
                downloads.data.isEmpty() -> FullScreenMessage(
                    title = stringResource(R.string.downloads_title),
                    message = stringResource(R.string.library_empty_downloads),
                )
                selectedTitle == null -> DownloadsOverview(
                    activeTitles = state.activeTitles,
                    downloadedTitles = state.downloadedTitles,
                    speeds = state.speeds,
                    focus = listFocus,
                    onOpen = { title -> selectedTitleId = title.mediaId },
                    onPlayTitle = { title ->
                        title.items.firstOrNull { it.isCompleted }?.let { item ->
                            viewModel.playDownload(item, onPlayDownload)
                        }
                    },
                    onPauseTitle = viewModel::pauseTitle,
                    onResumeTitle = viewModel::resumeTitle,
                    onRetryTitle = viewModel::retryTitle,
                    onRemoveTitle = { title -> pendingTitleRemoval = title },
                )
                else -> DownloadTitleDetail(
                    title = selectedTitle,
                    speeds = state.speeds,
                    focus = detailFocus,
                    onBack = { selectedTitleId = null },
                    onPlay = { item -> viewModel.playDownload(item, onPlayDownload) },
                    onPause = viewModel::pauseDownload,
                    onResume = viewModel::resumeDownload,
                    onRetry = viewModel::retryDownload,
                    onDelete = { pendingRemoval = it },
                    onPauseAll = { viewModel.pauseTitle(selectedTitle) },
                    onResumeAll = { viewModel.resumeTitle(selectedTitle) },
                    onDeleteAll = { pendingTitleRemoval = selectedTitle },
                )
            }
        }
    }

    pendingRemoval?.let { item ->
        val episode = item.episodeTitle?.takeIf { it.isNotBlank() }
            ?: item.episodeNumber?.let { stringResource(R.string.episode_short, it) }
        val label = if (item.episodeNumber != null && episode != null) "${item.title} · $episode" else item.title
        ConfirmDialog(
            title = stringResource(R.string.download_remove_title),
            message = stringResource(R.string.download_remove_message, label),
            confirmLabel = stringResource(R.string.confirm_remove),
            onConfirm = {
                pendingRemoval = null
                viewModel.removeDownload(item)
            },
            onDismiss = { pendingRemoval = null },
        )
    }
    pendingTitleRemoval?.let { title ->
        ConfirmDialog(
            title = pluralStringResource(R.plurals.downloads_delete_all_title, title.items.size),
            message = pluralStringResource(
                R.plurals.downloads_delete_all_message,
                title.items.size,
                title.items.size,
                title.title,
            ),
            confirmLabel = stringResource(R.string.confirm_remove),
            onConfirm = {
                pendingTitleRemoval = null
                title.items.forEach(viewModel::removeDownload)
            },
            onDismiss = { pendingTitleRemoval = null },
        )
    }
}

/**
 * The two sections of the Downloads tab, always both visible when anything is stored: active and
 * failed downloads on top, completed titles grouped by anime, series or film below.
 */
@Composable
private fun DownloadsOverview(
    activeTitles: List<DownloadTitle>,
    downloadedTitles: List<DownloadTitle>,
    speeds: Map<String, Long>,
    focus: FocusMemory,
    onOpen: (DownloadTitle) -> Unit,
    onPlayTitle: (DownloadTitle) -> Unit,
    onPauseTitle: (DownloadTitle) -> Unit,
    onResumeTitle: (DownloadTitle) -> Unit,
    onRetryTitle: (DownloadTitle) -> Unit,
    onRemoveTitle: (DownloadTitle) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = DarkFlixSpacing.ScreenVertical),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(R.string.downloads_title),
            style = MaterialTheme.typography.headlineLarge,
            color = Bone,
            modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(BANNER_MIN_WIDTH),
            contentPadding = PaddingValues(
                horizontal = DarkFlixSpacing.ScreenHorizontal,
                vertical = DarkFlixFocus.GridInset,
            ),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
            modifier = Modifier
                .fillMaxSize()
                .focusRestorer(),
        ) {
            item(key = "header-active", span = { GridItemSpan(maxLineSpan) }) {
                DownloadSectionHeader(
                    title = stringResource(R.string.downloads_section_active),
                    count = activeTitles.size,
                    active = true,
                )
            }
            if (activeTitles.isEmpty()) {
                item(key = "empty-active", span = { GridItemSpan(maxLineSpan) }) {
                    DownloadSectionEmptyHint(stringResource(R.string.downloads_section_active_empty))
                }
            }
            itemsIndexed(
                items = activeTitles,
                key = { _, title -> "active:${title.mediaId}" },
            ) { index, title ->
                ActiveTitleCard(
                    title = title,
                    speedBytesPerSecond = title.items.sumOf { speeds[it.id] ?: 0L },
                    onOpen = { onOpen(title) },
                    onPause = { onPauseTitle(title) },
                    onResume = { onResumeTitle(title) },
                    onRetry = { onRetryTitle(title) },
                    onCancel = { onRemoveTitle(title) },
                    modifier = Modifier.focusMemory(
                        memory = focus,
                        key = "active-title:${title.mediaId}",
                        isDefault = index == 0,
                    ),
                )
            }
            item(key = "header-downloaded", span = { GridItemSpan(maxLineSpan) }) {
                DownloadSectionHeader(
                    title = stringResource(R.string.downloads_section_downloaded),
                    count = downloadedTitles.size,
                    active = false,
                    modifier = Modifier.padding(top = 18.dp),
                )
            }
            if (downloadedTitles.isEmpty()) {
                item(key = "empty-downloaded", span = { GridItemSpan(maxLineSpan) }) {
                    DownloadSectionEmptyHint(stringResource(R.string.downloads_section_downloaded_empty))
                }
            }
            itemsIndexed(
                items = downloadedTitles,
                key = { _, title -> "downloaded:${title.mediaId}" },
            ) { index, title ->
                DownloadedTitleCard(
                    title = title,
                    onOpen = { onOpen(title) },
                    onPlay = { onPlayTitle(title) },
                    onDelete = { onRemoveTitle(title) },
                    modifier = Modifier.focusMemory(
                        memory = focus,
                        key = "downloaded-title:${title.mediaId}",
                        isDefault = activeTitles.isEmpty() && index == 0,
                    ),
                )
            }
        }
    }
}

@Composable
private fun DownloadSectionHeader(
    title: String,
    count: Int,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val accent = if (active) Ember else Success
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .height(24.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = Bone,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        DarkFlixBadge(
            text = count.toString(),
            containerColor = accent.copy(alpha = 0.18f),
            contentColor = accent,
        )
    }
}

@Composable
private fun DownloadSectionEmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = Mist,
        modifier = Modifier
            .fillMaxWidth()
            .clip(DarkFlixShapes.Card)
            .background(Color.White.copy(alpha = 0.04f))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    )
}

/**
 * A download card. The artwork and text open it; the action buttons sit below as siblings, since a remote
 * cannot reach a focusable nested inside another one.
 */
@Composable
private fun DownloadCardFrame(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = Umbra,
    summary: @Composable ColumnScope.() -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val firstAction = remember { FocusRequester() }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(containerColor, DarkFlixShapes.Card),
    ) {
        DarkFlixCard(
            onClick = onClick,
            modifier = modifier
                .fillMaxWidth()
                // By geometry, Down could skip Pause / Resume and land on the destructive button.
                .focusProperties { down = firstAction },
            // Not scaled: it would grow over its own buttons.
            focusedScale = 1f,
            containerColor = containerColor,
            baseRingWidth = 0.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                content = summary,
            )
        }
        Row(
            modifier = Modifier
                // Above the focused card, whose glow spills over its edges.
                .zIndex(2f)
                .padding(start = 10.dp, top = 8.dp, end = 10.dp, bottom = 10.dp)
                .focusRequester(firstAction)
                .focusGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = actions,
        )
    }
}

/** Active title card: clear ember accent, live progress and direct pause / resume / retry / cancel. */
@Composable
internal fun ActiveTitleCard(
    title: DownloadTitle,
    speedBytesPerSecond: Long,
    onOpen: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DownloadCardFrame(
        onClick = onOpen,
        modifier = modifier,
        containerColor = ACTIVE_CARD_COLOR,
        summary = {
            TitleBanner(
                title = title,
                active = true,
                imageHeight = BANNER_IMAGE_HEIGHT,
            )
            Text(
                text = title.title,
                style = MaterialTheme.typography.titleMedium,
                color = Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DownloadTitleBadges(title)
            Text(
                text = downloadActiveTitleSummary(title, speedBytesPerSecond),
                style = MaterialTheme.typography.labelMedium,
                color = BoneSoft,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            when {
                title.canResume -> DarkFlixButton(
                    text = stringResource(R.string.download_resume),
                    onClick = onResume,
                    icon = Icons.Filled.PlayArrow,
                    style = DarkFlixButtonStyle.Primary,
                )
                title.canPause -> DarkFlixButton(
                    text = stringResource(R.string.download_pause),
                    onClick = onPause,
                )
                title.items.any { it.isFailed } -> DarkFlixButton(
                    text = stringResource(R.string.retry),
                    onClick = onRetry,
                    icon = Icons.Filled.Refresh,
                )
            }
            DarkFlixButton(
                text = stringResource(R.string.cancel),
                onClick = onCancel,
                icon = Icons.Filled.Delete,
            )
        },
    )
}

/** Completed title card: green status, badges and direct play / delete next to opening the detail. */
@Composable
internal fun DownloadedTitleCard(
    title: DownloadTitle,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DownloadCardFrame(
        onClick = onOpen,
        modifier = modifier,
        summary = {
            TitleBanner(
                title = title,
                active = false,
                imageHeight = BANNER_IMAGE_HEIGHT,
            )
            Text(
                text = title.title,
                style = MaterialTheme.typography.titleMedium,
                color = Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            DownloadTitleBadges(title)
            Text(
                text = downloadTitleSummary(title, speedBytesPerSecond = 0L),
                style = MaterialTheme.typography.labelMedium,
                color = Mist,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        actions = {
            DarkFlixButton(
                text = stringResource(R.string.sources_play),
                onClick = onPlay,
                icon = Icons.Filled.PlayArrow,
                style = DarkFlixButtonStyle.Primary,
            )
            DarkFlixButton(
                text = stringResource(R.string.confirm_remove),
                onClick = onDelete,
                icon = Icons.Filled.Delete,
            )
        },
    )
}

/** Banner artwork, kind, colored status and progress (active) or offline badge (completed). */
@Composable
private fun TitleBanner(
    title: DownloadTitle,
    active: Boolean,
    imageHeight: androidx.compose.ui.unit.Dp,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(imageHeight)
            .clip(DarkFlixShapes.Card),
    ) {
        FallbackImage(
            urls = title.bannerUrls,
            contentDescription = title.title,
            fallbackLabel = title.title,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0.55f to Color.Transparent,
                        1f to Void.copy(alpha = 0.9f),
                    ),
                ),
        )
        DarkFlixBadge(
            text = downloadKindLabel(title),
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(6.dp),
        )
        val statusColors = titleStatusColors(title.status, title.allCompleted)
        DarkFlixBadge(
            text = downloadTitleStatusLabel(title),
            containerColor = statusColors.container,
            contentColor = statusColors.content,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(6.dp),
        )
        if (active && !title.allCompleted) {
            WatchProgressBar(
                fraction = title.fraction,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(8.dp),
            )
        }
    }
}

/** Language and resolution pills of a title, wrapped onto another line instead of being clipped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadTitleBadges(title: DownloadTitle) {
    val languages = title.languages.take(MAX_TITLE_BADGES)
    val qualities = title.qualities.take(MAX_TITLE_BADGES)
    if (languages.isEmpty() && qualities.isEmpty()) return
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        languages.forEach { language -> DownloadInfoBadge(language, languageBadge = true) }
        qualities.forEach { quality -> DownloadInfoBadge(quality, languageBadge = false) }
    }
}

/** One opened title: banner, title-level actions and every download of it, episodes in order. */
@Composable
private fun DownloadTitleDetail(
    title: DownloadTitle,
    speeds: Map<String, Long>,
    focus: FocusMemory,
    onBack: () -> Unit,
    onPlay: (DownloadItem) -> Unit,
    onPause: (DownloadItem) -> Unit,
    onResume: (DownloadItem) -> Unit,
    onRetry: (DownloadItem) -> Unit,
    onDelete: (DownloadItem) -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    val phone = LocalFormFactor.current == FormFactor.PHONE
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = DarkFlixSpacing.ScreenVertical),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DarkFlixButton(
                text = stringResource(R.string.back),
                onClick = onBack,
                icon = Icons.AutoMirrored.Filled.ArrowBack,
                modifier = Modifier.focusMemory(focus, "download-back"),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = title.title,
                    style = if (phone) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                    color = Bone,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = downloadTitleSummary(title, title.items.sumOf { speeds[it.id] ?: 0L }),
                    style = MaterialTheme.typography.labelMedium,
                    color = Mist,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                DownloadTitleBadges(title)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DarkFlixSpacing.ScreenHorizontal)
                .height(if (phone) DETAIL_BANNER_PHONE_HEIGHT else DETAIL_BANNER_HEIGHT)
                .clip(DarkFlixShapes.Card),
        ) {
            FallbackImage(
                urls = title.bannerUrls,
                contentDescription = title.title,
                fallbackLabel = title.title,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            0f to Void.copy(alpha = 0.9f),
                            0.55f to Void.copy(alpha = 0.35f),
                            1f to Color.Transparent,
                        ),
                    ),
            )
            DarkFlixBadge(
                text = downloadKindLabel(title),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
            )
            val statusColors = titleStatusColors(title.status, title.allCompleted)
            DarkFlixBadge(
                text = downloadTitleStatusLabel(title),
                containerColor = statusColors.container,
                contentColor = statusColors.content,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(10.dp),
            )
            WatchProgressBar(
                fraction = title.fraction,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(10.dp),
            )
            if (title.isSeries) {
                Text(
                    text = stringResource(R.string.downloads_episodes_progress, title.completedCount, title.items.size),
                    style = MaterialTheme.typography.titleSmall,
                    color = Bone,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(12.dp),
                )
            }
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (title.canPause) {
                DarkFlixButton(
                    text = stringResource(R.string.downloads_title_pause_all),
                    onClick = onPauseAll,
                    modifier = Modifier.focusMemory(focus, "download-pause-all"),
                )
            }
            if (title.canResume) {
                DarkFlixButton(
                    text = stringResource(R.string.downloads_title_resume_all),
                    onClick = onResumeAll,
                    icon = Icons.Filled.PlayArrow,
                    modifier = Modifier.focusMemory(focus, "download-resume-all"),
                )
            }
            if (title.items.any { it.isFailed }) {
                DarkFlixButton(
                    text = stringResource(R.string.retry),
                    onClick = { title.items.filter { it.isFailed }.forEach(onRetry) },
                    icon = Icons.Filled.Refresh,
                    modifier = Modifier.focusMemory(focus, "download-retry-all"),
                )
            }
            DarkFlixButton(
                text = stringResource(R.string.confirm_remove),
                onClick = onDeleteAll,
                icon = Icons.Filled.Delete,
                modifier = Modifier.focusMemory(focus, "download-delete-all"),
            )
        }
        LazyVerticalGrid(
            columns = if (phone) GridCells.Fixed(1) else GridCells.Fixed(2),
            contentPadding = PaddingValues(
                horizontal = DarkFlixSpacing.ScreenHorizontal,
                vertical = DarkFlixFocus.GridInset,
            ),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .focusRestorer(),
        ) {
            itemsIndexed(title.items, key = { _, item -> item.id }) { index, item ->
                DownloadEpisodeCard(
                    item = item,
                    title = title,
                    speedBytesPerSecond = if (item.status == DownloadStatus.DOWNLOADING) speeds[item.id] ?: 0L else 0L,
                    onPlay = { onPlay(item) },
                    onPause = { onPause(item) },
                    onResume = { onResume(item) },
                    onRetry = { onRetry(item) },
                    onDelete = { onDelete(item) },
                    modifier = Modifier.focusMemory(focus, "download-item:${item.id}", isDefault = index == 0),
                )
            }
        }
    }
}

/** One download of the opened title: artwork, episode, badges, progress, size, speed and actions. */
@Composable
internal fun DownloadEpisodeCard(
    item: DownloadItem,
    title: DownloadTitle,
    speedBytesPerSecond: Long,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val completed = item.isCompleted
    val failed = item.isFailed
    val downloading = item.status == DownloadStatus.DOWNLOADING
    DownloadCardFrame(
        onClick = {
            when {
                completed -> onPlay()
                failed -> onRetry()
            }
        },
        modifier = modifier,
        summary = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(EPISODE_ART_WIDTH)
                        .height(EPISODE_ART_HEIGHT)
                        .clip(DarkFlixShapes.Card),
                ) {
                    FallbackImage(
                        urls = title.bannerUrls,
                        contentDescription = null,
                        fallbackLabel = downloadItemLabel(item),
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(
                                Brush.verticalGradient(
                                    0.4f to Color.Transparent,
                                    1f to Void.copy(alpha = 0.9f),
                                ),
                            ),
                    )
                    DownloadPercentBadge(
                        percent = item.percent,
                        completed = completed,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp),
                    )
                    Text(
                        text = downloadItemShortLabel(item),
                        style = MaterialTheme.typography.labelMedium,
                        color = Bone,
                        maxLines = 1,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = downloadItemLabel(item),
                        style = MaterialTheme.typography.titleMedium,
                        color = Bone,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val details = downloadDetailsLine(
                        item = item,
                        speedBytesPerSecond = speedBytesPerSecond,
                    )
                    if (details.isNotBlank()) {
                        Text(
                            text = details,
                            style = MaterialTheme.typography.labelMedium,
                            color = BoneSoft,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item.language?.takeIf { it.isNotBlank() }?.let { language ->
                    DownloadInfoBadge(language, languageBadge = true)
                }
                item.qualityLabel?.takeIf { it.isNotBlank() }?.let { quality ->
                    DownloadInfoBadge(quality, languageBadge = false)
                }
                val colors = itemStatusColors(item.status, completed)
                DarkFlixBadge(
                    text = downloadStatusLabel(item.status).let { label ->
                        if (completed) stringResource(R.string.download_offline_ready) else label
                    },
                    containerColor = colors.container,
                    contentColor = colors.content,
                )
            }
            if (!completed && !failed) {
                WatchProgressBar(
                    fraction = item.fraction,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (failed) {
                Text(
                    text = item.errorMessage ?: stringResource(R.string.download_failed_generic),
                    style = MaterialTheme.typography.labelMedium,
                    color = Error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        actions = {
            when {
                completed -> DarkFlixButton(
                    text = stringResource(R.string.sources_play),
                    onClick = onPlay,
                    icon = Icons.Filled.PlayArrow,
                    style = DarkFlixButtonStyle.Primary,
                )
                failed -> DarkFlixButton(
                    text = stringResource(R.string.retry),
                    onClick = onRetry,
                    icon = Icons.Filled.Refresh,
                )
                item.status == DownloadStatus.PAUSED -> DarkFlixButton(
                    text = stringResource(R.string.download_resume),
                    onClick = onResume,
                    icon = Icons.Filled.PlayArrow,
                )
                item.status == DownloadStatus.DOWNLOADING -> DarkFlixButton(
                    text = stringResource(R.string.download_pause),
                    onClick = onPause,
                )
            }
            DarkFlixButton(
                text = stringResource(R.string.confirm_remove),
                onClick = onDelete,
                icon = Icons.Filled.Delete,
            )
        },
    )
}

/** Small colored pill for a language track or a resolution. */
@Composable
private fun DownloadInfoBadge(text: String, languageBadge: Boolean) {
    DarkFlixBadge(
        text = text,
        containerColor = if (languageBadge) LANGUAGE_BADGE_COLOR else QUALITY_BADGE_COLOR,
        contentColor = Bone,
    )
}

private data class BadgeColors(val container: Color, val content: Color)

private fun titleStatusColors(status: DownloadStatus, completed: Boolean): BadgeColors = when {
    completed || status == DownloadStatus.COMPLETED -> BadgeColors(Success, Color.Black)
    status == DownloadStatus.DOWNLOADING -> BadgeColors(Ember, OnEmber)
    status == DownloadStatus.FAILED -> BadgeColors(Error, OnEmber)
    else -> BadgeColors(SLATE_BADGE_COLOR, Bone)
}

private fun itemStatusColors(status: DownloadStatus, completed: Boolean): BadgeColors = when {
    completed -> BadgeColors(Success, Color.Black)
    status == DownloadStatus.DOWNLOADING -> BadgeColors(Ember, OnEmber)
    status == DownloadStatus.FAILED -> BadgeColors(Error, OnEmber)
    else -> BadgeColors(SLATE_BADGE_COLOR, Bone)
}

/** "Anime", "Série", "Film"... for a downloaded title. */
@Composable
private fun downloadKindLabel(title: DownloadTitle): String = when (title.type) {
    MediaType.ANIME -> stringResource(R.string.media_type_anime)
    MediaType.SERIES -> stringResource(R.string.media_type_series)
    MediaType.MOVIE -> stringResource(R.string.media_type_movie)
    MediaType.DOCUMENTARY -> stringResource(R.string.media_type_documentary)
    MediaType.CARTOON -> stringResource(R.string.media_type_cartoon)
    null -> if (title.isSeries) stringResource(R.string.offline_series) else stringResource(R.string.offline_films)
}

/** Status badge of a title banner: "Hors ligne" once everything is kept, else what is happening. */
@Composable
private fun downloadTitleStatusLabel(title: DownloadTitle): String = when {
    title.allCompleted -> stringResource(R.string.download_offline_ready)
    title.status == DownloadStatus.DOWNLOADING -> stringResource(R.string.downloads_title_downloading)
    title.status == DownloadStatus.QUEUED -> stringResource(R.string.downloads_title_queued)
    title.status == DownloadStatus.PAUSED -> stringResource(R.string.downloads_title_paused)
    title.status == DownloadStatus.FAILED -> stringResource(R.string.downloads_title_failed)
    else -> downloadStatusLabel(title.status)
}

/** "Anime · 4/8 épisodes · 42 % · 1080p · 2,1 Go" style summary of a stored or opened title. */
@Composable
private fun downloadTitleSummary(title: DownloadTitle, speedBytesPerSecond: Long): String {
    val episodes = if (title.isSeries) {
        if (title.items.size == 1) {
            title.items.first().let { downloadItemShortLabel(it) }
        } else {
            stringResource(R.string.downloads_episodes_progress, title.completedCount, title.items.size)
        }
    } else {
        null
    }
    return titleSummary(
        title = title,
        episodes = episodes,
        includePercent = !title.allCompleted,
        speedBytesPerSecond = speedBytesPerSecond,
    )
}

/** Summary of a title in the active section: only the rows still to finish are counted. */
@Composable
private fun downloadActiveTitleSummary(title: DownloadTitle, speedBytesPerSecond: Long): String {
    val episodes = if (title.isSeries) {
        if (title.items.size == 1) {
            title.items.first().let { downloadItemShortLabel(it) }
        } else {
            pluralStringResource(R.plurals.episode_count, title.items.size, title.items.size)
        }
    } else {
        null
    }
    return titleSummary(
        title = title,
        episodes = episodes,
        includePercent = true,
        speedBytesPerSecond = speedBytesPerSecond,
    )
}

@Composable
private fun titleSummary(
    title: DownloadTitle,
    episodes: String?,
    includePercent: Boolean,
    speedBytesPerSecond: Long,
): String {
    val kind = downloadKindLabel(title)
    val percent = if (includePercent) stringResource(R.string.download_progress_percent, title.percent) else null
    val speed = if (speedBytesPerSecond > 0) {
        DownloadFormatting.formatBytes(speedBytesPerSecond)?.let { stringResource(R.string.download_speed, it) }
    } else {
        null
    }
    val size = DownloadFormatting.formatBytes(title.totalBytes)?.takeIf { title.totalBytes > 0 }
    return listOfNotNull(kind, episodes, percent, speed, size).joinToString(" · ")
}

/** "Saison 1 · É3" for an episode, or "Film" for a film. */
@Composable
private fun downloadItemShortLabel(item: DownloadItem): String {
    val episodeNumber = item.episodeNumber ?: return stringResource(R.string.media_type_movie)
    val season = item.seasonNumber?.let { stringResource(R.string.season_short, it) }
    val episode = stringResource(R.string.episode_short, episodeNumber)
    return listOfNotNull(season, episode).joinToString(" · ")
}

/** The episode title when there is one, else its number; the film title otherwise. */
@Composable
private fun downloadItemLabel(item: DownloadItem): String {
    item.episodeTitle?.takeIf { it.isNotBlank() }?.let { return it }
    val episodeNumber = item.episodeNumber
    if (episodeNumber != null) return stringResource(R.string.episode_number, episodeNumber)
    return item.title
}

/** Percent, size and speed line of one download; language, resolution and status are badges. */
@Composable
private fun downloadDetailsLine(item: DownloadItem, speedBytesPerSecond: Long): String {
    val done = DownloadFormatting.formatBytes(item.bytesDownloaded.coerceAtLeast(0L))
    val total = DownloadFormatting.formatBytes(item.totalBytes)
    val size = when {
        item.status == DownloadStatus.COMPLETED -> total ?: done
        total != null && done != null -> "$done / $total"
        done != null && item.bytesDownloaded > 0 -> done
        else -> null
    }
    val speed = if (speedBytesPerSecond > 0) {
        DownloadFormatting.formatBytes(speedBytesPerSecond)?.let { stringResource(R.string.download_speed, it) }
    } else {
        null
    }
    val parts = buildList {
        if (item.bytesDownloaded > 0 || item.totalBytes > 0) {
            add(stringResource(R.string.download_progress_percent, item.percent))
        }
        size?.let { add(it) }
        speed?.let { add(it) }
    }
    return parts.joinToString(" · ")
}

private val BANNER_MIN_WIDTH = 340.dp
private val BANNER_IMAGE_HEIGHT = 160.dp
private val DETAIL_BANNER_HEIGHT = 200.dp
private val DETAIL_BANNER_PHONE_HEIGHT = 140.dp
private val EPISODE_ART_WIDTH = 132.dp
private val EPISODE_ART_HEIGHT = 74.dp
private const val MAX_TITLE_BADGES = 2

private val ACTIVE_CARD_COLOR = Color(0xFF1D1512)
private val LANGUAGE_BADGE_COLOR = Color(0xFF1E3A5F)
private val QUALITY_BADGE_COLOR = Color(0xFF4A3520)
private val SLATE_BADGE_COLOR = Color(0xFF3B3746)
