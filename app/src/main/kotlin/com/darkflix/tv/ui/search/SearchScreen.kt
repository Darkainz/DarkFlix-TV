package com.darkflix.tv.ui.search

import com.darkflix.tv.core.AppStrings
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixChip
import com.darkflix.tv.ui.components.DarkFlixLoadingIndicator
import com.darkflix.tv.ui.components.DarkFlixTextField
import com.darkflix.tv.ui.components.MediaPosterCard
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.components.requestFocusSafely
import com.darkflix.tv.ui.components.badgeLabel
import com.darkflix.tv.ui.theme.Corona
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.LocalFormFactor
import com.darkflix.tv.ui.theme.isTv
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.BoneSoft

/**
 * Global search: text field (remote and on-screen keyboard friendly), type filters, recent searches
 * while the query is empty, then results arriving source by source.
 */
@Composable
fun SearchScreen(
    viewModel: SearchViewModel,
    onOpenDetails: (mediaId: String) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val query by viewModel.queryText.collectAsStateWithLifecycle()
    val focus = rememberFocusMemory()

    // Initial focus on the field; back from a result puts it on that result again.
    LaunchedEffect(Unit) { focus.restore() }

    val searchFieldFocus = remember { FocusRequester() }
    val firstResultFocus = remember { FocusRequester() }
    val selectedChipFocus = remember { FocusRequester() }
    var searchBoxFocused by remember { mutableStateOf(false) }
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val minimumCellWidth = DarkFlixSizes.PosterWidth + 8.dp
        val availableWidth = maxWidth - DarkFlixSpacing.ScreenHorizontal * 2
        val firstRowCount = ((availableWidth + DarkFlixSpacing.CardGap) /
            (minimumCellWidth + DarkFlixSpacing.CardGap)).toInt().coerceAtLeast(1)

        LazyVerticalGrid(
            columns = GridCells.Adaptive(minimumCellWidth),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = DarkFlixSpacing.ScreenHorizontal,
                end = DarkFlixSpacing.ScreenHorizontal,
                top = DarkFlixSpacing.ScreenVertical,
                bottom = 48.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
        ) {
            fullWidth("field") {
                DarkFlixTextField(
                    value = query,
                    onValueChange = viewModel::onQueryChange,
                    placeholder = stringResource(R.string.search_placeholder),
                    leadingIcon = Icons.Filled.Search,
                    imeAction = ImeAction.Search,
                    onImeAction = viewModel::submit,
                    boxFocusRequester = searchFieldFocus,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        fontSize = 22.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 28.sp,
                    ),
                    trailingLabel = if (LocalFormFactor.current.isTv) stringResource(R.string.search_type_with_remote) else null,
                    fieldHeight = 54.dp,
                    verticalPadding = 13.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusMemory(focus, FIELD_KEY, isDefault = true)
                        .onFocusChanged { searchBoxFocused = it.isFocused }
                        .onPreviewKeyEvent { event ->
                            if (searchBoxFocused &&
                                event.type == KeyEventType.KeyDown &&
                                event.key == Key.DirectionDown
                            ) {
                                selectedChipFocus.requestFocusSafely()
                            } else {
                                false
                            }
                        },
                )
            }
            fullWidth("filters") {
                FilterChips(
                    selected = state.filter,
                    onSelect = viewModel::onFilterChange,
                    selectedFocus = selectedChipFocus,
                    modifier = Modifier.onPreviewKeyEvent { event ->
                        // A failed request (no result, field scrolled away) leaves the default D-pad move.
                        when {
                            event.type != KeyEventType.KeyDown -> false
                            event.key == Key.DirectionUp -> searchFieldFocus.requestFocusSafely()
                            event.key == Key.DirectionDown && state.results.isNotEmpty() ->
                                firstResultFocus.requestFocusSafely()
                            else -> false
                        }
                    },
                )
            }
            fullWidth("status") { SearchStatus(state) }
            if (state.phase == SearchPhase.Idle) {
                if (state.recentSearches.isNotEmpty()) {
                    fullWidth("recent") {
                        RecentSearches(state.recentSearches, viewModel::useRecent, viewModel::clearRecentSearches)
                    }
                }
            } else {
                itemsIndexed(state.results, key = { _, result -> result.media.id }) { index, result ->
                    MediaPosterCard(
                        media = result.media,
                        badges = listOf(result.media.badgeLabel) + result.sourceNames,
                        onClick = { viewModel.open(result.media) { onOpenDetails(result.media.id) } },
                        width = DarkFlixSizes.PosterWidth,
                        modifier = Modifier
                            .focusMemory(focus, result.media.id)
                            .then(if (index == 0) Modifier.focusRequester(firstResultFocus) else Modifier)
                            .onPreviewKeyEvent { event ->
                                if (index < firstRowCount &&
                                    event.type == KeyEventType.KeyDown &&
                                    event.key == Key.DirectionUp
                                ) {
                                    selectedChipFocus.requestFocusSafely()
                                } else {
                                    false
                                }
                            },
                    )
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.fullWidth(
    key: String,
    content: @Composable () -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun FilterChips(
    selected: SearchFilter,
    onSelect: (SearchFilter) -> Unit,
    selectedFocus: FocusRequester,
    modifier: Modifier = Modifier,
) {
    LazyRow(
        modifier = modifier.bleedHorizontally(CHIP_GLOW_ROOM),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(horizontal = CHIP_GLOW_ROOM, vertical = 6.dp),
    ) {
        items(SearchFilter.entries, key = { it.name }) { filter ->
            DarkFlixChip(
                text = filter.label,
                selected = filter == selected,
                onClick = { onSelect(filter) },
                modifier = if (filter == selected) Modifier.focusRequester(selectedFocus) else Modifier,
            )
        }
    }
}

/** "Recherche sur N sources…", result count, empty state and per-source failure notes. */
@Composable
private fun SearchStatus(state: SearchUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val phase = state.phase) {
            SearchPhase.Idle -> Text(
                text = stringResource(R.string.search_min_chars),
                style = MaterialTheme.typography.bodyMedium,
                color = Mist,
            )
            is SearchPhase.Searching -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DarkFlixLoadingIndicator(modifier = Modifier.size(24.dp))
                Text(
                    text = searchingLabel(phase, state.results.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = BoneSoft,
                )
            }
            SearchPhase.Done -> if (state.isEmpty) {
                Text(
                    text = stringResource(R.string.search_no_results_for, state.query.trim()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Bone,
                )
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(text = stringResource(R.string.search_results), style = MaterialTheme.typography.headlineSmall, color = Bone)
                    Text(
                        text = "· " + pluralStringResource(R.plurals.title_count, state.results.size, state.results.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Mist,
                    )
                }
            }
            SearchPhase.NoProviders -> Text(
                text = stringResource(R.string.search_no_sources),
                style = MaterialTheme.typography.bodyMedium,
                color = Bone,
            )
        }
        state.authNotes.forEach { note ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = Corona, modifier = Modifier.size(20.dp))
                Text(text = note, style = MaterialTheme.typography.bodyMedium, color = Bone)
            }
        }
        state.failureNotes.forEach { note ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = Corona, modifier = Modifier.size(16.dp))
                Text(text = note, style = MaterialTheme.typography.labelMedium, color = Mist)
            }
        }
    }
}

@Composable
private fun RecentSearches(recent: List<String>, onUse: (String) -> Unit, onClear: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text = stringResource(R.string.search_recent), style = MaterialTheme.typography.headlineSmall, color = Bone)
        LazyRow(
            modifier = Modifier.bleedHorizontally(CHIP_GLOW_ROOM).focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(horizontal = CHIP_GLOW_ROOM, vertical = 6.dp),
        ) {
            items(recent, key = { it }) { query ->
                DarkFlixChip(text = query, selected = false, onClick = { onUse(query) })
            }
            item(key = "clear") { DarkFlixButton(text = stringResource(R.string.clear), onClick = onClear) }
        }
    }
}

/** "Recherche sur 3 sources… (12 résultats)". */
internal fun searchingLabel(phase: SearchPhase.Searching, resultCount: Int): String {
    val sources = AppStrings.plural(R.plurals.search_source_count, phase.total, phase.total)
    val answered = phase.total - phase.pending
    val progress = if (answered > 0) {
        AppStrings.get(R.string.search_progress, answered, phase.total, resultCount(resultCount).lowercase())
    } else {
        ""
    }
    return AppStrings.get(R.string.search_searching, sources, progress)
}

internal fun resultCount(count: Int): String =
    if (count == 0) AppStrings.get(R.string.result_none) else AppStrings.plural(R.plurals.result_count, count, count)

private const val FIELD_KEY = "search-field"

private val CHIP_GLOW_ROOM = 20.dp

/** Widens a row by [amount] on each side, so its focus halo is not clipped; pair with content padding. */
private fun Modifier.bleedHorizontally(amount: Dp) = layout { measurable, constraints ->
    val extra = amount.roundToPx()
    val placeable = measurable.measure(
        constraints.copy(
            minWidth = constraints.minWidth + extra * 2,
            maxWidth = constraints.maxWidth + extra * 2,
        ),
    )
    layout(placeable.width - extra * 2, placeable.height) { placeable.place(-extra, 0) }
}
