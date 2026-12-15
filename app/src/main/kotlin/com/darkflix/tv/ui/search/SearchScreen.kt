package com.darkflix.tv.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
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
import com.darkflix.tv.ui.theme.DarkFlixAccentOrange
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.DarkFlixTextMuted
import com.darkflix.tv.ui.theme.DarkFlixTextPrimary
import com.darkflix.tv.ui.theme.DarkFlixTextSecondary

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

    LazyVerticalGrid(
        columns = GridCells.Adaptive(DarkFlixSizes.PosterWidth + 8.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = DarkFlixSpacing.ScreenHorizontal,
            end = DarkFlixSpacing.ScreenHorizontal,
            top = DarkFlixSpacing.ScreenVertical,
            bottom = 48.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ItemGap),
        verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.ItemGap),
    ) {
        fullWidth("field") {
            DarkFlixTextField(
                value = query,
                onValueChange = viewModel::onQueryChange,
                placeholder = "Rechercher un film, une série, un anime…",
                leadingIcon = Icons.Filled.Search,
                imeAction = ImeAction.Search,
                onImeAction = viewModel::submit,
                modifier = Modifier
                    .widthIn(max = 900.dp)
                    .focusMemory(focus, FIELD_KEY, isDefault = true),
            )
        }
        fullWidth("filters") { FilterChips(state.filter, viewModel::onFilterChange) }
        fullWidth("status") { SearchStatus(state) }
        if (state.phase == SearchPhase.Idle) {
            if (state.recentSearches.isNotEmpty()) {
                fullWidth("recent") {
                    RecentSearches(state.recentSearches, viewModel::useRecent, viewModel::clearRecentSearches)
                }
            }
        } else {
            items(state.results, key = { it.media.id }) { result ->
                MediaPosterCard(
                    media = result.media,
                    badges = result.sourceNames,
                    onClick = { viewModel.open(result.media) { onOpenDetails(result.media.id) } },
                    modifier = Modifier.focusMemory(focus, result.media.id),
                )
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.grid.LazyGridScope.fullWidth(
    key: String,
    content: @Composable () -> Unit,
) = item(key = key, span = { GridItemSpan(maxLineSpan) }) { content() }

@Composable
private fun FilterChips(selected: SearchFilter, onSelect: (SearchFilter) -> Unit) {
    LazyRow(
        modifier = Modifier.focusRestorer(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 6.dp),
    ) {
        items(SearchFilter.entries, key = { it.name }) { filter ->
            DarkFlixChip(text = filter.label, selected = filter == selected, onClick = { onSelect(filter) })
        }
    }
}

/** "Recherche sur N sources…", result count, empty state and per-source failure notes. */
@Composable
private fun SearchStatus(state: SearchUiState) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (val phase = state.phase) {
            SearchPhase.Idle -> Text(
                text = "Saisissez au moins 2 caractères.",
                style = MaterialTheme.typography.bodyMedium,
                color = DarkFlixTextMuted,
            )
            is SearchPhase.Searching -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DarkFlixLoadingIndicator(modifier = Modifier.size(24.dp))
                Text(
                    text = searchingLabel(phase, state.results.size),
                    style = MaterialTheme.typography.bodyMedium,
                    color = DarkFlixTextSecondary,
                )
            }
            SearchPhase.Done -> Text(
                text = if (state.isEmpty) "Aucun résultat pour « ${state.query.trim()} »." else resultCount(state.results.size),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.isEmpty) DarkFlixTextPrimary else DarkFlixTextSecondary,
            )
            SearchPhase.NoProviders -> Text(
                text = "Aucune source de recherche n’est activée pour ce filtre. Activez-en une dans Réglages.",
                style = MaterialTheme.typography.bodyMedium,
                color = DarkFlixTextPrimary,
            )
        }
        state.authNotes.forEach { note ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = DarkFlixAccentOrange, modifier = Modifier.size(20.dp))
                Text(text = note, style = MaterialTheme.typography.bodyMedium, color = DarkFlixTextPrimary)
            }
        }
        state.failureNotes.forEach { note ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Warning, contentDescription = null, tint = DarkFlixAccentOrange, modifier = Modifier.size(16.dp))
                Text(text = note, style = MaterialTheme.typography.labelMedium, color = DarkFlixTextMuted)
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
        Text(text = "Recherches récentes", style = MaterialTheme.typography.headlineSmall, color = DarkFlixTextPrimary)
        LazyRow(
            modifier = Modifier.focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(vertical = 6.dp),
        ) {
            items(recent, key = { it }) { query ->
                DarkFlixChip(text = query, selected = false, onClick = { onUse(query) })
            }
            item(key = "clear") { DarkFlixButton(text = "Effacer", onClick = onClear) }
        }
    }
}

/** "Recherche sur 3 sources… (12 résultats)". */
internal fun searchingLabel(phase: SearchPhase.Searching, resultCount: Int): String {
    val sources = if (phase.total > 1) "${phase.total} sources" else "1 source"
    val answered = phase.total - phase.pending
    val progress = if (answered > 0) " ($answered/${phase.total} ont répondu, ${resultCount(resultCount).lowercase()})" else ""
    return "Recherche sur $sources…$progress"
}

internal fun resultCount(count: Int): String = when (count) {
    0 -> "Aucun résultat"
    1 -> "1 résultat"
    else -> "$count résultats"
}

private const val FIELD_KEY = "search-field"
