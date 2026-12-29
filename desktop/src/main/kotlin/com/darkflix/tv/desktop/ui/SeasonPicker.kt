package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Plurals
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Ember
import com.darkflix.tv.ui.theme.Glass08
import com.darkflix.tv.ui.theme.Glass15
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Umbra

/** "Saison 8" and, when the season has a name of its own, "Arc Water Seven". */
internal data class SeasonName(val number: String, val arc: String?) {
    val full: String get() = listOfNotNull(number, arc).joinToString(" · ")
}

private val SEASON_PREFIX = Regex("""^(?:saison|season|s)\s*0*(\d+)(?:\s*[-–—:·]\s*|$)""", RegexOption.IGNORE_CASE)

/**
 * Splits a season's title, which providers write as "S08 - Arc Water Seven", "Saison 2" or a plain name.
 * A prefix is only dropped when it repeats the season's own number, so no other number is ever hidden.
 */
internal fun seasonName(season: Season): SeasonName {
    val number = if (season.number == 0) {
        AppStrings.get(Texts.season_specials)
    } else {
        AppStrings.get(Texts.season_number, season.number)
    }
    val title = season.title.trim()
    val prefix = SEASON_PREFIX.find(title)
    val rest = if (prefix != null && prefix.groupValues[1].toIntOrNull() == season.number) {
        title.substring(prefix.range.last + 1).trim()
    } else {
        title
    }
    return SeasonName(number, rest.takeIf { it.isNotEmpty() && !it.equals(number, ignoreCase = true) })
}

internal fun episodeCountLabel(count: Int): String = AppStrings.plural(Plurals.pc_episode_count, count, count)

/**
 * The season on screen, with arrows to its neighbours and a list of them all. [counts] gives the number of
 * episodes of the seasons where it is known.
 */
@Composable
internal fun SeasonPicker(
    seasons: List<Season>,
    selectedId: String?,
    counts: (Season) -> Int?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val index = seasons.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val selected = seasons.getOrNull(index) ?: return
    var open by remember { mutableStateOf(false) }
    var wasOpen by remember { mutableStateOf(false) }
    val button = remember { FocusRequester() }
    // The keyboard goes back to where it was when the list closes.
    LaunchedEffect(open) {
        if (open) wasOpen = true else if (wasOpen) button.requestFocus()
    }
    val several = seasons.size > 1

    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (several) {
            ArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, AppStrings.get(Texts.pc_previous_season), index > 0) {
                onSelect(seasons[index - 1].id)
            }
        }
        Box(Modifier.weight(1f, fill = false)) {
            val content: @Composable (Boolean) -> Unit = { active ->
                Row(
                    Modifier
                        .widthIn(max = 520.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) Glass15 else Glass08)
                        .border(1.dp, if (active || open) Ember else Color.Transparent, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        seasonName(selected).full, style = MaterialTheme.typography.titleMedium, color = Bone,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                    if (several) Icon(Icons.Filled.ArrowDropDown, contentDescription = null, tint = Ember)
                }
            }
            if (several) Pressable({ open = true }, Modifier.focusRequester(button), content) else content(false)
            if (open) SeasonList(seasons, index, counts, onSelect = { open = false; onSelect(it) }, onClose = { open = false })
        }
        if (several) {
            ArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, AppStrings.get(Texts.pc_next_season), index < seasons.lastIndex) {
                onSelect(seasons[index + 1].id)
            }
        }
    }
}

@Composable
private fun ArrowButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    val circle: @Composable (Boolean) -> Unit = { active ->
        Box(
            Modifier.size(40.dp).alpha(if (enabled) 1f else 0.35f).clip(CircleShape)
                .background(if (active && enabled) Glass15 else Glass08)
                .border(1.dp, if (active) Bone else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = description, tint = Bone) }
    }
    // Still there when it can do nothing, so the keyboard does not lose its place at either end.
    Pressable({ if (enabled) onClick() }) { active -> circle(active) }
}

@Composable
private fun SeasonList(
    seasons: List<Season>,
    selected: Int,
    counts: (Season) -> Int?,
    onSelect: (String) -> Unit,
    onClose: () -> Unit,
) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = (selected - 2).coerceAtLeast(0))
    val gap = with(LocalDensity.current) { 6.dp.roundToPx() }
    val position = remember(gap) { BelowAnchor(gap) }
    val focus = remember { arrayOfNulls<FocusManager>(1) }
    Popup(
        popupPositionProvider = position,
        onDismissRequest = onClose,
        properties = PopupProperties(focusable = true),
        // On the layer itself, so it works even before an entry has the focus.
        onPreviewKeyEvent = { event ->
            val down = event.type == KeyEventType.KeyDown
            when (event.key) {
                // Both halves of the press, so that the window never takes Escape for "go back".
                Key.Escape -> { if (down) onClose(); true }
                Key.DirectionDown -> { if (down) focus[0]?.moveFocus(FocusDirection.Down); true }
                Key.DirectionUp -> { if (down) focus[0]?.moveFocus(FocusDirection.Up); true }
                else -> false
            }
        },
    ) {
        focus[0] = LocalFocusManager.current
        val current = remember { FocusRequester() }
        // Once per opening: an entry scrolled out and back must not pull the focus to itself.
        var focused by remember { mutableStateOf(false) }
        Box(
            Modifier
                .width(460.dp)
                .heightIn(max = 420.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Umbra)
                .border(1.dp, Glass15, RoundedCornerShape(12.dp)),
        ) {
            LazyColumn(Modifier.fillMaxWidth().padding(6.dp), state = state) {
                itemsIndexed(seasons, key = { _, season -> season.id }) { position, season ->
                    val here = position == selected
                    if (here) LaunchedEffect(Unit) {
                        if (!focused) {
                            focused = true
                            current.requestFocus()
                        }
                    }
                    val name = seasonName(season)
                    val target = if (here) Modifier.fillMaxWidth().focusRequester(current) else Modifier.fillMaxWidth()
                    Pressable({ onSelect(season.id) }, target) { active ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                .background(if (active) Glass15 else if (here) Glass08 else Color.Transparent)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(name.number, style = MaterialTheme.typography.labelMedium, color = if (here) Ember else Mist)
                                name.arc?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Bone) }
                            }
                            counts(season)?.let { Text(episodeCountLabel(it), style = MaterialTheme.typography.bodySmall, color = Mist) }
                            if (here) Icon(Icons.Filled.Check, contentDescription = null, tint = Ember, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            // Sized after the list: a full-height bar would otherwise stretch a short list to the maximum.
            Box(Modifier.matchParentSize()) {
                VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            }
        }
    }
}

/** Under the button, however tall it is, and moved inside the window when there is no room. */
private class BelowAnchor(private val gap: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(
            anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (anchorBounds.bottom + gap).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
        )
}
