package com.darkflix.tv.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.R
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.ui.components.DarkFlixBadge
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixButtonStyle
import com.darkflix.tv.ui.components.DarkFlixCard
import com.darkflix.tv.ui.components.DarkFlixChip
import com.darkflix.tv.ui.components.DarkFlixDialog
import com.darkflix.tv.ui.components.FallbackImage
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.WatchProgressBar
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.player.PlayerIcons
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.DarkFlixShapes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.Glass10
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.OnEmber
import com.darkflix.tv.ui.theme.Success
import com.darkflix.tv.ui.theme.Umbra
import com.darkflix.tv.ui.theme.Void

/** Focus keys of the overview, so the screen can send the focus back to one of them. */
internal object DownloadsFocusKeys {
    const val MANAGE = "manage"
    const val SELECT_ALL = "select-all"
    const val DELETE_SELECTED = "delete-selected"
    fun row(key: String) = "row:$key"
    fun more(key: String) = "more:$key"
    fun action(key: String) = "action:$key"
    fun filter(category: DownloadCategory?) = "filter:${category?.name ?: "ALL"}"

    /** The row a focus key belongs to, or null for a key outside the rows. */
    fun rowKeyOf(focusKey: String?): String? =
        focusKey?.takeIf { key -> listOf(row(""), more(""), action("")).any(key::startsWith) }
            ?.substringAfter(':')
}

/** What the overview of the Downloads tab shows. */
internal class DownloadsOverviewModel(
    val state: DownloadsUiState,
    /** Rows of the selected category. */
    val rows: List<DownloadRow>,
    /** Categories present; the chips only show when there is more than one. */
    val categories: List<DownloadCategory>,
    val category: DownloadCategory?,
    val selecting: Boolean,
    /** Keys of the checked rows among [rows]. */
    val selected: Set<String>,
)

internal class DownloadsOverviewActions(
    val onFilter: (DownloadCategory?) -> Unit,
    val onManage: () -> Unit,
    val onSelectAll: () -> Unit,
    val onDeleteSelected: () -> Unit,
    val onDone: () -> Unit,
    /** A tap or OK on the row: play, open or check it, as the screen decides. */
    val onClick: (DownloadRow) -> Unit,
    val onMore: (DownloadRow) -> Unit,
    val onPause: (DownloadTitle) -> Unit,
    val onResume: (DownloadTitle) -> Unit,
    val onRetry: (DownloadTitle) -> Unit,
)

/**
 * The compact list of the Downloads tab: one short row per title, unfinished downloads first, with the
 * storage used, a category filter and a selection mode to delete several at once.
 */
@Composable
internal fun DownloadsOverview(
    model: DownloadsOverviewModel,
    actions: DownloadsOverviewActions,
    focus: FocusMemory,
    gridState: LazyGridState,
) {
    val phone = LocalFormFactor.current == FormFactor.PHONE
    val active = model.rows.filter { it.active }
    val finished = model.rows.filterNot { it.active }
    val sections = active.isNotEmpty() && finished.isNotEmpty()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = DarkFlixSpacing.ScreenVertical),
        verticalArrangement = Arrangement.spacedBy(if (phone) 4.dp else 8.dp),
    ) {
        OverviewHeader(model, actions, focus)
        // Outside the list: nothing there takes the focus, so a remote could never scroll back to it.
        StorageLine(
            used = model.state.usedBytes,
            free = model.state.freeBytes,
            modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        )
        LazyVerticalGrid(
            state = gridState,
            columns = if (phone) GridCells.Fixed(1) else UpToTwoColumns,
            contentPadding = PaddingValues(
                start = DarkFlixSpacing.ScreenHorizontal,
                end = DarkFlixSpacing.ScreenHorizontal,
                top = LIST_INSET,
                // The last row and its ring stay clear of a TV's overscan.
                bottom = maxOf(LIST_INSET, DarkFlixSpacing.ScreenVertical),
            ),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .fillMaxSize()
                .focusRestorer(),
        ) {
            if (model.categories.size > 1) {
                item(key = "filters", span = { GridItemSpan(maxLineSpan) }) {
                    FilterChips(model, actions.onFilter, focus)
                }
            }
            if (sections) sectionHeader("header-active", R.string.downloads_section_active, active.size, Ember)
            downloadRowItems(active, model, actions, focus)
            if (sections) sectionHeader("header-done", R.string.downloads_section_downloaded, finished.size, Success)
            downloadRowItems(finished, model, actions, focus)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun OverviewHeader(model: DownloadsOverviewModel, actions: DownloadsOverviewActions, focus: FocusMemory) {
    val phone = LocalFormFactor.current == FormFactor.PHONE
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.downloads_title),
                style = if (phone) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                color = Bone,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // The same place to enter the selection and to leave it.
            if (model.selecting) {
                DarkFlixButton(
                    text = stringResource(R.string.downloads_select_done),
                    onClick = actions.onDone,
                    style = DarkFlixButtonStyle.Primary,
                    modifier = Modifier.focusMemory(focus, "select-done"),
                )
            } else {
                DarkFlixButton(
                    text = stringResource(R.string.downloads_manage),
                    onClick = actions.onManage,
                    modifier = Modifier.focusMemory(focus, DownloadsFocusKeys.MANAGE),
                )
            }
        }
        if (model.selecting) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DarkFlixButton(
                    text = stringResource(R.string.download_select_all),
                    onClick = actions.onSelectAll,
                    modifier = Modifier.focusMemory(focus, DownloadsFocusKeys.SELECT_ALL),
                )
                DarkFlixButton(
                    text = stringResource(R.string.downloads_delete_count, model.selected.size),
                    onClick = actions.onDeleteSelected,
                    enabled = model.selected.isNotEmpty(),
                    icon = Icons.Filled.Delete,
                    modifier = Modifier.focusMemory(focus, DownloadsFocusKeys.DELETE_SELECTED),
                )
            }
        }
    }
}

/** "X used · Y free" and the share of the room the downloads take; only the former when free is unknown. */
@Composable
private fun StorageLine(used: Long, free: Long?, modifier: Modifier = Modifier) {
    val usedText = DownloadFormatting.formatBytes(used) ?: return
    val freeText = free?.let { DownloadFormatting.formatBytes(it) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = if (freeText != null) {
                stringResource(R.string.downloads_storage, usedText, freeText)
            } else {
                stringResource(R.string.downloads_storage_used, usedText)
            },
            style = MaterialTheme.typography.labelMedium,
            color = Mist,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (free != null && used + free > 0) {
            WatchProgressBar(
                fraction = (used.toDouble() / (used + free)).toFloat(),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterChips(
    model: DownloadsOverviewModel,
    onFilter: (DownloadCategory?) -> Unit,
    focus: FocusMemory,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        (listOf(null) + model.categories).forEach { category ->
            val isSelected = category == model.category
            DarkFlixChip(
                text = when (category) {
                    null -> stringResource(R.string.downloads_filter_all, model.state.titles.size)
                    DownloadCategory.FILMS -> stringResource(R.string.offline_films)
                    DownloadCategory.SERIES -> stringResource(R.string.offline_series)
                    DownloadCategory.ANIMES -> stringResource(R.string.downloads_filter_animes)
                },
                selected = isSelected,
                onClick = { onFilter(category) },
                modifier = Modifier
                    .focusMemory(focus, DownloadsFocusKeys.filter(category))
                    // The chip only shows it with its colour.
                    .semantics { selected = isSelected },
            )
        }
    }
}

private fun LazyGridScope.sectionHeader(key: String, title: Int, count: Int, accent: Color) {
    item(key = key, span = { GridItemSpan(maxLineSpan) }) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .width(4.dp)
                    .height(18.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(accent),
            )
            Text(
                text = stringResource(title),
                style = MaterialTheme.typography.titleMedium,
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
}

private fun LazyGridScope.downloadRowItems(
    rows: List<DownloadRow>,
    model: DownloadsOverviewModel,
    actions: DownloadsOverviewActions,
    focus: FocusMemory,
) {
    val first = model.rows.firstOrNull()?.key
    items(rows, key = { it.key }) { row ->
        DownloadListRow(
            row = row,
            progress = model.state.progress[row.title.mediaId].orEmpty(),
            speedBytesPerSecond = row.title.items.sumOf { model.state.speeds[it.id] ?: 0L },
            selecting = model.selecting,
            checked = row.key in model.selected,
            isDefault = row.key == first,
            actions = actions,
            focus = focus,
        )
    }
}

/**
 * One title: the row itself opens or plays it, and its buttons sit beside it as siblings, since a
 * remote cannot reach a focusable nested inside another one.
 */
@Composable
private fun DownloadListRow(
    row: DownloadRow,
    progress: List<WatchProgress>,
    speedBytesPerSecond: Long,
    selecting: Boolean,
    checked: Boolean,
    isDefault: Boolean,
    actions: DownloadsOverviewActions,
    focus: FocusMemory,
) {
    val title = row.title
    val watch = if (row.active) WatchSummary() else watchSummary(title, progress)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Umbra, DarkFlixShapes.Card),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DarkFlixCard(
            onClick = { actions.onClick(row) },
            modifier = Modifier
                .weight(1f)
                .focusMemory(focus, DownloadsFocusKeys.row(row.key), isDefault = isDefault)
                .then(
                    if (selecting) {
                        Modifier.semantics {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(checked)
                        }
                    } else {
                        Modifier
                    },
                ),
            focusedScale = 1f,
            containerColor = Color.Transparent,
            baseRingWidth = 0.dp,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // Smaller on a phone, where the buttons leave little room to the text.
                val thumbnailWidth = when {
                    LocalFormFactor.current != FormFactor.PHONE -> THUMBNAIL_WIDTH
                    row.active -> PHONE_ACTIVE_THUMBNAIL_WIDTH
                    else -> PHONE_THUMBNAIL_WIDTH
                }
                Box(
                    modifier = Modifier
                        .size(thumbnailWidth, thumbnailWidth * 9 / 16)
                        .clip(DarkFlixShapes.Card),
                ) {
                    FallbackImage(
                        urls = title.bannerUrls,
                        contentDescription = null,
                        fallbackLabel = title.title,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (selecting) CheckMark(checked, Modifier.align(Alignment.TopStart).padding(4.dp))
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = title.title,
                        style = MaterialTheme.typography.titleSmall,
                        color = Bone,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (row.active) {
                            activeMeta(title, speedBytesPerSecond)
                        } else {
                            finishedMeta(title, watch)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = if (row.active && title.items.any { it.isFailed }) {
                            MaterialTheme.colorScheme.error
                        } else {
                            Mist
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (row.active || watch.fraction > 0f) {
                        WatchProgressBar(
                            fraction = if (row.active) title.fraction else watch.fraction,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        if (!selecting) {
            if (row.active) {
                val modifier = Modifier.focusMemory(focus, DownloadsFocusKeys.action(row.key))
                // One button whatever its action, so the focus stays on it when the status changes.
                val action: Triple<ImageVector, Int, (DownloadTitle) -> Unit>? = when {
                    title.canResume -> Triple(Icons.Filled.PlayArrow, R.string.download_resume, actions.onResume)
                    title.canPause -> Triple(PlayerIcons.Pause, R.string.download_pause, actions.onPause)
                    title.items.any { it.isFailed } -> Triple(Icons.Filled.Refresh, R.string.retry, actions.onRetry)
                    else -> null
                }
                if (action != null) {
                    val (icon, label, onAction) = action
                    RowIconButton(icon, "${stringResource(label)} ${title.title}", { onAction(title) }, modifier)
                }
            }
            RowIconButton(
                icon = Icons.Filled.MoreVert,
                label = stringResource(R.string.downloads_more, title.title),
                onClick = { actions.onMore(row) },
                modifier = Modifier.focusMemory(focus, DownloadsFocusKeys.more(row.key)),
            )
        }
    }
}

@Composable
private fun RowIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    DarkFlixCard(
        onClick = onClick,
        modifier = modifier
            .padding(end = 4.dp)
            .size(48.dp)
            .semantics { contentDescription = label },
        shape = DarkFlixShapes.Pill,
        focusedScale = 1f,
        containerColor = Glass10,
        focusedContainerColor = Ember,
        baseRingWidth = 0.dp,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = Bone,
            modifier = Modifier
                .align(Alignment.Center)
                .size(20.dp),
        )
    }
}

@Composable
private fun CheckMark(checked: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(if (checked) Ember else Void.copy(alpha = 0.7f))
            // Visible on dark artwork too.
            .border(2.dp, Bone, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = Icons.Filled.Check,
                contentDescription = null,
                tint = OnEmber,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** "Échec · 42 % · S1 · É3 · 1,2 Mo/s · 2,1 Go" of an unfinished title. */
@Composable
private fun activeMeta(title: DownloadTitle, speedBytesPerSecond: Long): String {
    val status = when {
        title.items.any { it.isFailed } -> stringResource(R.string.downloads_title_failed)
        title.status == DownloadStatus.QUEUED -> stringResource(R.string.downloads_title_queued)
        title.status == DownloadStatus.PAUSED -> stringResource(R.string.downloads_title_paused)
        else -> null
    }
    val speed = if (speedBytesPerSecond > 0) {
        DownloadFormatting.formatBytes(speedBytesPerSecond)?.let { stringResource(R.string.download_speed, it) }
    } else {
        null
    }
    return listOfNotNull(
        status,
        stringResource(R.string.download_progress_percent, title.percent),
        episodesLabel(title),
        speed,
        sizeLabel(title),
    ).joinToString(" · ")
}

/** "Reprendre à 48 min · 1080p · 2,1 Go" for a film, "8 épisodes · 3 non vus · 2,1 Go" for a series. */
@Composable
private fun finishedMeta(title: DownloadTitle, watch: WatchSummary): String {
    val parts = if (title.isSeries) {
        listOf(
            episodesLabel(title),
            when {
                watch.allWatched -> stringResource(R.string.episode_watched)
                watch.unwatchedCount > 0 -> pluralStringResource(
                    R.plurals.downloads_unwatched,
                    watch.unwatchedCount,
                    watch.unwatchedCount,
                )
                else -> null
            },
        )
    } else {
        listOf(
            when {
                watch.resumeMs > 0 -> resumeLabel(watch.resumeMs)
                watch.allWatched -> stringResource(R.string.episode_watched)
                else -> title.languages.firstOrNull()
            },
            title.qualities.firstNotNullOfOrNull(::resolutionLabel),
        )
    }
    return (parts + sizeLabel(title)).filterNotNull().joinToString(" · ")
}

/** The single episode ("S1 · É3") or how many there are; null for a film. */
@Composable
private fun episodesLabel(title: DownloadTitle): String? = when {
    !title.isSeries -> null
    title.items.size == 1 -> downloadItemShortLabel(title.items.first())
    else -> pluralStringResource(R.plurals.episode_count, title.items.size, title.items.size)
}

private fun sizeLabel(title: DownloadTitle): String? =
    title.totalBytes.takeIf { it > 0 }?.let { DownloadFormatting.formatBytes(it) }

@Composable
private fun resumeLabel(positionMs: Long): String {
    val minutes = (positionMs / 60_000L).toInt().coerceAtLeast(1)
    return if (minutes < 60) {
        stringResource(R.string.downloads_resume_minutes, minutes)
    } else {
        stringResource(R.string.downloads_resume_hours, minutes / 60, minutes % 60)
    }
}

/**
 * The options of one row. The focus starts on the first button, which is never the destructive one.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadRowMenu(
    row: DownloadRow,
    onPlay: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val firstFocus = remember { FocusRequester() }
    // A film still downloading has nothing to play nor episodes to list.
    val canPlay = !row.title.isSeries && !row.active
    val canOpen = row.title.isSeries
    val first = Modifier.focusRequester(firstFocus)
    DarkFlixDialog(title = row.title.title, onDismiss = onDismiss) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ButtonGap),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (canPlay) {
                DarkFlixButton(
                    text = stringResource(R.string.sources_play),
                    onClick = onPlay,
                    icon = Icons.Filled.PlayArrow,
                    modifier = first,
                )
            }
            if (canOpen) {
                DarkFlixButton(
                    text = stringResource(R.string.downloads_see_episodes),
                    onClick = onOpen,
                    modifier = first,
                )
            }
            DarkFlixButton(
                text = stringResource(if (row.active) R.string.downloads_cancel_download else R.string.confirm_remove),
                onClick = onDelete,
                icon = Icons.Filled.Delete,
            )
            DarkFlixButton(
                text = stringResource(R.string.close),
                onClick = onDismiss,
                modifier = if (canPlay || canOpen) Modifier else first,
            )
        }
    }
    LaunchedEffect(Unit) { firstFocus.requestFocusSafely() }
}

private val THUMBNAIL_WIDTH = 112.dp
private val PHONE_THUMBNAIL_WIDTH = 96.dp
private val PHONE_ACTIVE_THUMBNAIL_WIDTH = 80.dp

/** Narrowest column in which a row with its two buttons stays readable. */
private val MIN_COLUMN_WIDTH = 380.dp

/** Two columns when both are wide enough, else one (an upright tablet). */
private object UpToTwoColumns : GridCells {
    override fun Density.calculateCrossAxisCellSizes(availableSize: Int, spacing: Int): List<Int> {
        val half = (availableSize - spacing) / 2
        return if (half >= MIN_COLUMN_WIDTH.roundToPx()) {
            listOf(availableSize - spacing - half, half)
        } else {
            listOf(availableSize)
        }
    }
}

/** Vertical room for the focus halo, which a lazy grid would clip. */
private val LIST_INSET = 14.dp
