package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Plurals
import com.darkflix.tv.core.Texts
import com.darkflix.tv.playback.PanelEntry
import com.darkflix.tv.playback.PanelGroup
import com.darkflix.tv.playback.PanelStatus
import com.darkflix.tv.playback.key
import com.darkflix.tv.playback.sameAs
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.ui.player.PlayerUiState
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist

/** One line of the sources panel. [key] stays the same while the list grows, so the keyboard stays on its line. */
internal sealed interface PanelRow {
    val key: String

    /** A note is only read: the keyboard passes over it. */
    val selectable: Boolean get() = true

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

    /** WebView2 reports no server list: it is the page's own. */
    data object ServerInPage : PanelRow {
        override val key get() = "server-in-page"
        override val selectable get() = false
    }
}

/** The lines of the panel: providers, and for each unfolded one "Automatique" then its real players. */
internal fun panelRows(state: PlayerUiState, expanded: Set<String>): List<PanelRow> = buildList {
    state.previousSource?.let { add(PanelRow.Previous(it)) }
    state.sourceGroups.forEach { group ->
        val open = group.providerId in expanded
        add(PanelRow.Provider(group, open))
        if (!open) return@forEach
        if (group.auto != null) add(PanelRow.Auto(group))
        group.entries.forEach { entry ->
            add(PanelRow.Player(entry, group.providerName))
            if (entry.current && state.isEmbed) add(PanelRow.ServerInPage)
        }
    }
}

/** What the panel asks of the player and of the screen. */
internal class SourceActions(
    val pick: (StreamSource) -> Unit,
    val auto: (providerId: String) -> Unit,
    val back: () -> Unit,
    val retry: () -> Unit,
    /** Asks the providers that failed again. */
    val search: () -> Unit,
    /** What already plays was picked: a choice or an episode still being prepared is dropped. */
    val keep: () -> Unit,
    val close: () -> Unit,
)

/**
 * The open panel: which providers are unfolded, which line the keyboard is on, and whether it has done its
 * job. The line is chosen when the panel opens and only the viewer moves it: the list grows as providers
 * answer, and the keyboard must not jump with it.
 */
internal class SourceMenu(opened: PlayerUiState) {
    private val episodeId = opened.request?.episode?.id
    private val endedAtOpen = opened.isEnded

    /** The source playing when the viewer last asked for another one. */
    private var askedFrom: String? = null

    private var expanded by mutableStateOf(opened.sourceGroups.filter { it.current }.map { it.providerId }.toSet())
    private var cursor by mutableStateOf(start(panelRows(opened, expanded))?.key)

    fun rows(state: PlayerUiState): List<PanelRow> = panelRows(state, expanded)

    /** The line of the keyboard among [rows]. */
    fun selected(rows: List<PanelRow>): PanelRow? = rows.firstOrNull { it.selectable && it.key == cursor } ?: start(rows)

    fun press(key: PanelKey, state: PlayerUiState, actions: SourceActions) {
        val rows = rows(state)
        val row = selected(rows) ?: return
        when (key) {
            PanelKey.UP, PanelKey.DOWN -> {
                val lines = rows.filter { it.selectable }
                val to = lines.indexOfFirst { it.key == row.key } + if (key == PanelKey.UP) -1 else 1
                cursor = lines[to.coerceIn(0, lines.lastIndex)].key
            }
            PanelKey.OPEN -> if (row is PanelRow.Provider) {
                cursor = row.key
                expanded = expanded + row.group.providerId
            }
            PanelKey.CLOSE -> {
                val providerId = when (row) {
                    is PanelRow.Provider -> row.group.providerId
                    is PanelRow.Auto -> row.group.providerId
                    is PanelRow.Player -> row.entry.source.providerId
                    else -> return
                }
                expanded = expanded - providerId
                cursor = "provider:$providerId"
            }
            PanelKey.ACTIVATE -> choose(row, state, actions)
        }
    }

    /** A click on [row], or Enter on it. */
    fun choose(row: PanelRow, state: PlayerUiState, actions: SourceActions) {
        cursor = row.key
        val current = state.request?.source ?: return
        when (row) {
            is PanelRow.Previous -> {
                askedFrom = current.key
                actions.back()
            }
            is PanelRow.Provider -> {
                val id = row.group.providerId
                when (row.group.status) {
                    PanelStatus.FAILED -> actions.search()
                    PanelStatus.EMPTY -> Unit
                    else -> expanded = if (row.expanded) expanded - id else expanded + id
                }
            }
            is PanelRow.Auto -> {
                if (row.group.auto?.sameAs(current) == true && state.error == null) {
                    actions.keep()
                    actions.close()
                } else {
                    askedFrom = current.key
                    actions.auto(row.group.providerId)
                }
            }
            is PanelRow.Player -> {
                if (row.entry.unavailable != null) return
                val source = row.entry.source
                // The source already playing needs nothing but the panel gone, or another try when it failed.
                if (source.sameAs(current)) {
                    if (state.error != null) actions.retry() else actions.keep()
                    actions.close()
                } else {
                    askedFrom = current.key
                    actions.pick(source)
                }
            }
            PanelRow.ServerInPage -> Unit
        }
    }

    /**
     * True once what the viewer asked for plays, or with the episode the panel lists, or when playback ends
     * under it. A source that cannot be prepared, or the player moving on before any choice, leaves it open.
     */
    fun isDone(state: PlayerUiState): Boolean =
        state.request?.episode?.id != episodeId ||
            (askedFrom != null && state.request?.source?.key != askedFrom) ||
            (state.isEnded && !endedAtOpen)

    /** The source playing, or its provider, or the first line. */
    private fun start(rows: List<PanelRow>): PanelRow? =
        rows.firstOrNull { it is PanelRow.Player && it.entry.current }
            ?: rows.firstOrNull { it is PanelRow.Provider && it.group.current }
            ?: rows.firstOrNull { it.selectable }
}

/**
 * The sources of what is playing, beside the video rather than over it: a web page is a window of its own
 * above anything the app draws. The keyboard is read by the player screen, so that it works while the page
 * has it: no line takes the focus of its own.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SourcePanel(menu: SourceMenu, state: PlayerUiState, actions: SourceActions) {
    val rows = menu.rows(state)
    val selected = menu.selected(rows)?.key
    val at = rows.indexOfFirst { it.key == selected }
    val scroll = rememberScrollState()
    val shown = remember { BringIntoViewRequester() }
    // The line of the keyboard stays in sight, when it moves and when providers answer above it.
    LaunchedEffect(selected, at) {
        // The first frame can come before the panel is measured.
        repeat(2) { withFrameNanos {} }
        shown.bringIntoView()
    }
    Column(Modifier.width(PANEL_WIDTH).fillMaxHeight().background(Glass08).padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(AppStrings.get(Texts.sources), style = MaterialTheme.typography.titleMedium, color = Bone, modifier = Modifier.weight(1f))
            Pressable(actions.close, Modifier.focusProperties { canFocus = false }) { active ->
                Icon(Icons.Filled.Close, contentDescription = AppStrings.get(Texts.close), tint = if (active) Ember else Bone)
            }
        }
        // Above the list, where it stays in sight.
        if (state.searchingSources) {
            Text(AppStrings.get(Texts.source_searching_more), style = MaterialTheme.typography.bodySmall, color = Mist)
        }
        Box(Modifier.weight(1f)) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(scroll).padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rows.forEach { row ->
                    key(row.key) {
                        val highlighted = row.key == selected
                        Line(
                            row, state, highlighted,
                            if (highlighted) Modifier.bringIntoViewRequester(shown) else Modifier,
                        ) { menu.choose(row, state, actions) }
                    }
                }
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
        }
    }
}

@Composable
private fun Line(row: PanelRow, state: PlayerUiState, highlighted: Boolean, modifier: Modifier, onClick: () -> Unit) {
    when (row) {
        is PanelRow.Previous -> PanelItem(
            AppStrings.get(Texts.source_back_to_previous, row.source.label), onClick, highlighted, modifier,
            busy = state.switchingSource == row.source.key,
        )
        is PanelRow.Provider -> PanelItem(
            row.group.providerName, onClick, highlighted, modifier,
            subtitle = providerSummary(row.group),
            trailing = providerMark(row, state.searchingSources),
            current = row.group.current,
        )
        is PanelRow.Auto -> PanelItem(
            AppStrings.get(Texts.source_auto), onClick, highlighted, modifier,
            subtitle = row.group.reason?.let(::pickReasonText),
            indent = true,
        )
        is PanelRow.Player -> {
            val entry = row.entry
            PanelItem(
                entry.name.ifBlank { row.providerName }, onClick, highlighted, modifier,
                subtitle = entry.unavailable ?: sourceSummary(entry.source).takeIf { it.isNotBlank() },
                trailing = if (entry.current) AppStrings.get(Texts.source_playing) else null,
                current = entry.current,
                busy = state.switchingSource == entry.source.key,
                dimmed = entry.unavailable != null,
                indent = true,
            )
        }
        PanelRow.ServerInPage -> Text(
            AppStrings.get(Texts.source_server_in_page),
            style = MaterialTheme.typography.bodySmall,
            color = Mist,
            modifier = Modifier.padding(start = 26.dp, end = 10.dp),
        )
    }
}

/** [highlighted]: the keyboard is here. [current]: this is what plays. */
@Composable
private fun PanelItem(
    title: String,
    onClick: () -> Unit,
    highlighted: Boolean,
    modifier: Modifier,
    subtitle: String? = null,
    trailing: String? = null,
    current: Boolean = false,
    busy: Boolean = false,
    dimmed: Boolean = false,
    indent: Boolean = false,
) {
    Pressable(
        onClick,
        modifier
            .fillMaxWidth()
            .padding(start = if (indent) 16.dp else 0.dp)
            .focusProperties { canFocus = false }
            .semantics { selected = highlighted },
    ) { hovered ->
        val shape = RoundedCornerShape(10.dp)
        Row(
            Modifier.fillMaxWidth()
                .clip(shape)
                .background(
                    when {
                        highlighted || hovered -> Glass15
                        current -> Ember.copy(alpha = 0.18f)
                        else -> Glass08
                    },
                )
                .border(2.dp, if (highlighted) Ember else Color.Transparent, shape)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                // Only the name is muted: the reason under it has to stay readable.
                Text(title, style = MaterialTheme.typography.bodyMedium, color = if (dimmed) Mist else Bone, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Mist, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), color = Ember, strokeWidth = 2.dp)
            } else {
                if (trailing != null) Text(trailing, style = MaterialTheme.typography.labelMedium, color = Ember, maxLines = 1)
                if (current && indent) Icon(Icons.Filled.Check, contentDescription = null, tint = Ember, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * What a provider's line offers: another search when it failed and none is running, unfolding when it has
 * something.
 */
internal fun providerMark(row: PanelRow.Provider, searching: Boolean): String? = when (row.group.status) {
    PanelStatus.FAILED -> AppStrings.get(Texts.retry).takeUnless { searching }
    PanelStatus.EMPTY -> null
    else -> if (row.expanded) "−" else "+"
}

/** Where a provider stands: searching, its players with the best one's known facts, nothing, or a failure. */
internal fun providerSummary(group: PanelGroup): String {
    val count = group.entries.size
    val players = if (count > 0) AppStrings.plural(Plurals.source_player_count, count, count) else null
    val auto = group.auto
    val state = when {
        group.status == PanelStatus.SEARCHING -> AppStrings.get(Texts.source_searching)
        group.status == PanelStatus.EMPTY -> AppStrings.get(Texts.source_nothing_found)
        group.status == PanelStatus.FAILED -> AppStrings.get(Texts.source_failed)
        auto == null -> AppStrings.get(Texts.source_none_usable)
        else -> sourceSummary(auto).takeIf { it.isNotBlank() }
    }
    return listOfNotNull(players, state).joinToString(" · ")
}

private val PANEL_WIDTH = 340.dp
