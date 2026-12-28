package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.desktop.data.DesktopContainer
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.browse.BrowseViewModel
import com.darkflix.tv.ui.components.MediaFormat
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.home.HomeViewModel
import com.darkflix.tv.ui.library.LibraryTab
import com.darkflix.tv.ui.library.LibraryViewModel
import com.darkflix.tv.ui.search.SearchFilter
import com.darkflix.tv.ui.search.SearchPhase
import com.darkflix.tv.ui.search.SearchViewModel
import com.darkflix.tv.ui.search.searchingLabel
import com.darkflix.tv.ui.theme.Bone
import com.darkflix.tv.ui.theme.Mist

/** Posters filling the width, under [header]. */
@Composable
private fun PosterGrid(header: @Composable () -> Unit, content: LazyGridScope.() -> Unit) {
    val state = rememberLazyGridState()
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(CARD_WIDTH),
            state = state,
            contentPadding = PaddingValues(start = 28.dp, end = 28.dp, top = 16.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) { header() }
            content()
        }
        VerticalScrollbar(rememberScrollbarAdapter(state), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

@Composable
fun BrowseScreen(container: DesktopContainer, navigator: Navigator, entry: Entry, section: CatalogSection) {
    val viewModel = entryViewModel(entry) { BrowseViewModel(section.name, container.providerManager, container.library) }
    val state by viewModel.uiState.collectAsState()
    val items = (state as? UiState.Content<List<Media>>)?.data.orEmpty()
    PosterGrid(
        header = {
            Column {
                SectionTitle(HomeViewModel.sectionTitle(section))
                StateContent(state, empty = AppStrings.get(Texts.home_empty_title), onRetry = viewModel::retry) {}
            }
        },
    ) {
        items(items, key = { it.id }, contentType = { "poster" }) { media ->
            PosterCard(media, { viewModel.open(media) { navigator.push(Route.Details(media.id)) } })
        }
    }
}

@Composable
fun SearchScreen(container: DesktopContainer, navigator: Navigator, entry: Entry) {
    val viewModel = entryViewModel(entry) { SearchViewModel(container.providerManager, container.library) }
    val state by viewModel.uiState.collectAsState()
    val query by viewModel.queryText.collectAsState()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    PosterGrid(
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = viewModel::onQueryChange,
                    placeholder = { Text(AppStrings.get(Texts.search_placeholder), color = Mist) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchFilter.entries.forEach {
                        PillButton(it.label, { viewModel.onFilterChange(it) }, selected = state.filter == it)
                    }
                }
                when (val phase = state.phase) {
                    SearchPhase.Idle -> {
                        Text(AppStrings.get(Texts.search_min_chars), style = MaterialTheme.typography.bodyMedium, color = Mist)
                        if (state.recentSearches.isNotEmpty()) {
                            SectionTitle(AppStrings.get(Texts.search_recent))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                state.recentSearches.forEach { PillButton(it, { viewModel.useRecent(it) }) }
                                PillButton(AppStrings.get(Texts.clear), viewModel::clearRecentSearches)
                            }
                        }
                    }
                    is SearchPhase.Searching -> Loading(searchingLabel(phase, state.results.size))
                    SearchPhase.NoProviders -> Text(AppStrings.get(Texts.search_no_sources), style = MaterialTheme.typography.bodyMedium, color = Mist)
                    SearchPhase.Done -> Text(
                        if (state.results.isEmpty()) AppStrings.get(Texts.search_no_results_for, state.query) else AppStrings.get(Texts.search_results),
                        style = MaterialTheme.typography.headlineMedium,
                        color = Bone,
                    )
                }
                (state.authNotes + state.failureNotes).forEach {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = Mist)
                }
            }
        },
    ) {
        items(state.results, key = { it.media.id }, contentType = { "poster" }) { result ->
            PosterCard(
                result.media,
                { viewModel.open(result.media) { navigator.push(Route.Details(result.media.id)) } },
                caption = listOfNotNull(result.media.releaseYear?.toString(), result.sourceNames.joinToString(", ")).joinToString(" · "),
            )
        }
    }
}

private class Shelf(val media: Media, val progress: Float?, val caption: String?)

@Composable
fun LibraryScreen(container: DesktopContainer, navigator: Navigator, entry: Entry) {
    val viewModel = entryViewModel(entry) { LibraryViewModel(LibraryTab.FAVORITES, container.library) }
    val state by viewModel.uiState.collectAsState()
    var confirm by remember { mutableStateOf<Confirmation?>(null) }
    val content: UiState<List<Shelf>> = when (state.tab) {
        LibraryTab.FAVORITES -> state.favorites.shelves { Shelf(it, null, null) }
        LibraryTab.RECENT -> state.recentlyViewed.shelves { Shelf(it, null, null) }
        LibraryTab.CONTINUE -> state.continueWatching.shelves {
            Shelf(it.media, it.progress.fraction, MediaFormat.progressLabel(it.progress))
        }
        LibraryTab.HISTORY -> state.history.shelves {
            Shelf(it.media, it.progress.fraction, MediaFormat.progressLabel(it.progress))
        }
    }
    val empty = AppStrings.get(
        when (state.tab) {
            LibraryTab.FAVORITES -> Texts.library_empty_favorites
            LibraryTab.CONTINUE -> Texts.library_empty_continue
            LibraryTab.HISTORY -> Texts.library_empty_history
            LibraryTab.RECENT -> Texts.library_empty_recent
        },
    )
    val items = (content as? UiState.Content<List<Shelf>>)?.data.orEmpty()
    PosterGrid(
        header = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SectionTitle(AppStrings.get(Texts.library_title))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    LibraryTab.entries.forEach {
                        PillButton(it.label, { viewModel.selectTab(it) }, selected = state.tab == it)
                    }
                    if (items.isNotEmpty() && state.tab == LibraryTab.HISTORY) {
                        PillButton(AppStrings.get(Texts.settings_clear_history), {
                            confirm = Confirmation(
                                Texts.confirm_clear_history_title, Texts.library_clear_history_message,
                                Texts.confirm_erase, viewModel::clearHistory,
                            )
                        })
                    }
                    if (items.isNotEmpty() && state.tab == LibraryTab.RECENT) {
                        PillButton(AppStrings.get(Texts.clear), {
                            confirm = Confirmation(
                                Texts.library_clear_recent_title, Texts.library_clear_recent_message,
                                Texts.confirm_erase, viewModel::clearRecentlyViewed,
                            )
                        })
                    }
                }
                StateContent(content, empty = empty) {}
            }
        },
    ) {
        items(items, key = { it.media.id }, contentType = { "poster" }) { shelf ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PosterCard(
                    shelf.media,
                    { viewModel.open(shelf.media) { navigator.push(Route.Details(shelf.media.id)) } },
                    progress = shelf.progress,
                    caption = shelf.caption,
                )
                if (state.tab == LibraryTab.FAVORITES) {
                    PillButton(AppStrings.get(Texts.library_remove), { viewModel.removeFavorite(shelf.media) }, Modifier.padding(start = 3.dp))
                }
            }
        }
    }
    confirm?.let { ConfirmDialog(it) { confirm = null } }
}

private fun <T> UiState<List<T>>.shelves(shelf: (T) -> Shelf): UiState<List<Shelf>> = when (this) {
    is UiState.Content -> UiState.Content(data.map(shelf))
    UiState.Loading -> UiState.Loading
    UiState.Empty -> UiState.Empty
    is UiState.Error -> this
}
