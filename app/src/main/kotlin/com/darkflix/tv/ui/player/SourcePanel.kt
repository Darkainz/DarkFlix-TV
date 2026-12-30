package com.darkflix.tv.ui.player

import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.darkflix.tv.R
import com.darkflix.tv.playback.EmbedTracks
import com.darkflix.tv.playback.PanelEntry
import com.darkflix.tv.playback.PanelGroup
import com.darkflix.tv.playback.PanelStatus
import com.darkflix.tv.playback.PickReason
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.key
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.components.touchTap
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15

/** What the sources panel shows, taken from the player's state and from the page under it. */
internal data class SourcePanelState(
    val groups: List<PanelGroup>,
    val searching: Boolean = false,
    /** The source the viewer left, to go back to. */
    val previous: StreamSource? = null,
    /** Key of the source whose link is being prepared. */
    val switching: String? = null,
    val notice: String? = null,
    /** What plays is a web page: its servers are the page's own. */
    val web: Boolean = false,
    val servers: EmbedTracks = EmbedTracks(),
)

/** One line of the panel. [key] stays the same while the list grows, so that the focus stays on its line. */
internal sealed interface PanelRow {
    val key: String

    data class Previous(val source: StreamSource) : PanelRow {
        override val key get() = "previous"
    }

    data class Provider(val group: PanelGroup, val expanded: Boolean) : PanelRow {
        override val key get() = "provider:${group.providerId}"
    }

    data class Auto(val group: PanelGroup) : PanelRow {
        override val key get() = "auto:${group.providerId}"
    }

    data class Player(val entry: PanelEntry, val providerName: String) : PanelRow {
        override val key get() = "player:${entry.source.key}"
    }

    /** A server the page itself offers for the source playing. */
    data class Server(val index: Int, val label: String, val active: Boolean) : PanelRow {
        override val key get() = "server:$index"
    }

    /** The page says nothing of its servers. */
    data object ServerInPage : PanelRow {
        override val key get() = "server-in-page"
    }
}

/** The lines of the panel: providers, and for each expanded one "Automatique" then its real players. */
internal fun panelRows(state: SourcePanelState, expanded: Set<String>): List<PanelRow> = buildList {
    state.previous?.let { add(PanelRow.Previous(it)) }
    state.groups.forEach { group ->
        val open = group.providerId in expanded
        add(PanelRow.Provider(group, open))
        if (!open) return@forEach
        if (group.auto != null) add(PanelRow.Auto(group))
        group.entries.forEach { entry ->
            add(PanelRow.Player(entry, group.providerName))
            if (entry.current && state.web) {
                if (state.servers.labels.isEmpty()) {
                    add(PanelRow.ServerInPage)
                } else {
                    state.servers.labels.forEachIndexed { index, label ->
                        add(PanelRow.Server(index, label, index == state.servers.active))
                    }
                }
            }
        }
    }
}

/**
 * The sources of what is playing, over the player: providers, and for each "Automatique" and its real
 * players. It takes the focus when it opens and keeps it until it closes; Back closes it.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun SourcePanel(
    state: SourcePanelState,
    onAuto: (providerId: String) -> Unit,
    onPick: (StreamSource) -> Unit,
    onBack: () -> Unit,
    onServer: (Int) -> Unit,
    /** Asks the providers that failed again. */
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onClose)
    var expanded by remember { mutableStateOf(state.groups.filter { it.current }.map { it.providerId }.toSet()) }
    val rows = panelRows(state, expanded)
    // Chosen once: the list grows as providers answer, and the focus must not follow it around.
    val target = remember {
        (rows.firstOrNull { it is PanelRow.Player && it.entry.current } ?: rows.firstOrNull { it is PanelRow.Provider })?.key
    }
    // From the top, unless the source playing is far down the list.
    val anchor = rows.indexOfFirst { it.key == target }.let { if (it > 4) it - 2 else 0 }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = anchor)
    // A lazy list keeps its first line in place: providers answering above it would go unseen. Until the
    // viewer moves, the list is held where the source playing shows with as much as possible above it.
    var moved by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { if (it is DragInteraction.Start) moved = true }
    }
    SideEffect { if (!moved) listState.requestScrollToItem(anchor) }
    val targetFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        // The row is only there to take the focus once it has been laid out.
        withFrameNanos {}
        if (target == null || runCatching { targetFocus.requestFocus() }.isFailure) {
            runCatching { closeFocus.requestFocus() }
        }
    }

    Column(
        modifier
            .background(DfxSurface)
            // A tap on the panel itself must not reach the dimmed picture behind, which closes it.
            .pointerInput(Unit) { detectTapGestures {} }
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup()
            .onPreviewKeyEvent {
                if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (it.nativeKeyEvent.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> moved = true
                    KeyEvent.KEYCODE_ESCAPE -> {
                        onClose()
                        return@onPreviewKeyEvent true
                    }
                }
                false
            }
            .padding(horizontal = 18.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.sources),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                color = DfxOnSurface,
                modifier = Modifier.weight(1f),
            )
            DfxActionButton(
                text = stringResource(R.string.close),
                modifier = Modifier.focusRequester(closeFocus),
                onClick = onClose,
            )
        }
        // Above the list, where it stays in sight: rows the list gains above the viewer are not scrolled to.
        if (state.searching) PanelNote(stringResource(R.string.source_searching_more))
        state.notice?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = DfxPrimary)
        }
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(bottom = 32.dp),
            modifier = Modifier.fillMaxWidth().testTag(SOURCE_PANEL_LIST),
        ) {
            items(rows, key = { it.key }) { row ->
                val focus = if (row.key == target) Modifier.focusRequester(targetFocus) else Modifier
                when (row) {
                    is PanelRow.Previous -> PanelItem(
                        title = stringResource(R.string.source_back_to_previous, row.source.label),
                        trailing = if (state.switching == row.source.key) stringResource(R.string.preparing) else null,
                        modifier = focus,
                        onClick = onBack,
                    )
                    is PanelRow.Provider -> PanelItem(
                        title = row.group.providerName,
                        subtitle = providerSummary(row.group),
                        // A failed provider is searched again from its line, once the search running is over;
                        // with nothing, there is nothing to unfold.
                        trailing = when (row.group.status) {
                            PanelStatus.FAILED -> if (state.searching) null else stringResource(R.string.retry)
                            PanelStatus.EMPTY -> null
                            else -> if (row.expanded) "−" else "+"
                        },
                        selected = row.group.current,
                        modifier = focus,
                        onClick = {
                            moved = true
                            val id = row.group.providerId
                            when (row.group.status) {
                                PanelStatus.FAILED -> onRetry()
                                PanelStatus.EMPTY -> Unit
                                else -> expanded = if (row.expanded) expanded - id else expanded + id
                            }
                        },
                    )
                    is PanelRow.Auto -> PanelItem(
                        title = stringResource(R.string.source_auto),
                        subtitle = row.group.reason?.let { pickReasonText(it) },
                        indent = true,
                        modifier = focus,
                        onClick = { onAuto(row.group.providerId) },
                    )
                    is PanelRow.Player -> {
                        val source = row.entry.source
                        PanelItem(
                            title = row.entry.name.ifBlank { row.providerName },
                            subtitle = row.entry.unavailable ?: sourceSummary(source).takeIf { it.isNotBlank() },
                            trailing = when {
                                state.switching == source.key -> stringResource(R.string.preparing)
                                row.entry.current -> stringResource(R.string.source_playing)
                                else -> null
                            },
                            selected = row.entry.current,
                            // Still focusable, so that its reason can be read.
                            dimmed = row.entry.unavailable != null,
                            indent = true,
                            modifier = focus,
                            onClick = { if (row.entry.unavailable == null) onPick(source) },
                        )
                    }
                    is PanelRow.Server -> PanelItem(
                        title = "${stringResource(R.string.player_server)} · ${row.label}",
                        trailing = if (row.active) "✓" else null,
                        selected = row.active,
                        indent = true,
                        modifier = focus.padding(start = 16.dp),
                        onClick = { onServer(row.index) },
                    )
                    PanelRow.ServerInPage -> PanelNote(stringResource(R.string.source_server_in_page))
                }
            }
        }
    }
}

@Composable
private fun PanelNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = DfxMuted,
        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
    )
}

@Composable
private fun PanelItem(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    selected: Boolean = false,
    dimmed: Boolean = false,
    indent: Boolean = false,
) {
    val shape = RoundedCornerShape(12.dp)
    val container = if (selected) DfxPrimary.copy(alpha = 0.18f) else Glass08
    Surface(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().padding(start = if (indent) 16.dp else 0.dp).touchTap(onClick = onClick),
        shape = ClickableSurfaceDefaults.shape(shape = shape),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = DfxOnSurface,
            focusedContainerColor = Glass15,
            focusedContentColor = DfxOnSurface,
        ),
        border = ClickableSurfaceDefaults.border(focusedBorder = Border(BorderStroke(2.dp, DfxFocus), shape = shape)),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                // Only the name is muted: the reason under it has to stay readable.
                Text(
                    title,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (dimmed) DfxMuted else DfxOnSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = DfxMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            trailing?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = DfxPrimary, maxLines = 1) }
        }
    }
}

/** Where a provider stands: searching, its players with the best one's known facts, nothing, or a failure. */
@Composable
private fun providerSummary(group: PanelGroup): String {
    val count = group.entries.size
    val players = if (count > 0) pluralStringResource(R.plurals.source_player_count, count, count) else null
    val state = when {
        group.status == PanelStatus.SEARCHING -> stringResource(R.string.source_searching)
        group.status == PanelStatus.EMPTY -> stringResource(R.string.source_nothing_found)
        group.status == PanelStatus.FAILED -> stringResource(R.string.source_failed)
        group.auto == null -> stringResource(R.string.source_none_usable)
        else -> sourceSummary(group.auto!!).takeIf { it.isNotBlank() }
    }
    return listOfNotNull(players, state).joinToString(" · ")
}

/** The language and quality a source is known to have; nothing is guessed. */
internal fun sourceSummary(source: StreamSource): String = listOfNotNull(
    sourceVersionBadge(source.language) ?: source.language?.let(PlaybackFormatting::languageLabel),
    source.qualityLabel?.trim()?.takeIf { it.isNotEmpty() },
).joinToString(" · ")

/** Why "Automatique" takes the player it takes. */
@Composable
internal fun pickReasonText(reason: PickReason): String = stringResource(
    when (reason) {
        PickReason.ONLY -> R.string.source_reason_only
        PickReason.LANGUAGE -> R.string.source_reason_language
        PickReason.QUALITY -> R.string.source_reason_quality
        PickReason.RELIABILITY -> R.string.source_reason_reliability
        PickReason.PLAYER -> R.string.source_reason_player
        PickReason.DEFAULT -> R.string.source_reason_default
    },
)

internal const val SOURCE_PANEL_LIST = "source-panel-list"
