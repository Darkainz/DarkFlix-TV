package com.darkflix.tv.ui.library

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.darkflix.tv.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.darkflix.tv.LibraryTab
import com.darkflix.tv.data.library.ContinueWatchingItem
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.components.ConfirmDialog
import com.darkflix.tv.ui.components.ContinueWatchingCard
import com.darkflix.tv.ui.components.DarkFlixButton
import com.darkflix.tv.ui.components.DarkFlixChip
import com.darkflix.tv.ui.components.FullScreenMessage
import com.darkflix.tv.ui.components.LoadingScreen
import com.darkflix.tv.ui.components.MediaPosterCard
import com.darkflix.tv.ui.components.PlayTarget
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.FocusMemory
import com.darkflix.tv.ui.components.focusMemory
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.components.resolvePlayAction
import com.darkflix.tv.ui.theme.DarkFlixFocus
import com.darkflix.tv.ui.theme.DarkFlixSizes
import com.darkflix.tv.ui.theme.DarkFlixSpacing
import com.darkflix.tv.ui.theme.Mist
import com.darkflix.tv.ui.theme.Bone

/** Pending confirmation of the library screen. */
private enum class PendingConfirm { CLEAR_HISTORY, CLEAR_RECENT }

/**
 * Bibliothèque: tabs Favoris / Continuer / Historique / Vus récemment. A long press on a favorite
 * removes it (with confirmation); the history tabs can be cleared.
 */
@Composable
fun LibraryScreen(
    viewModel: LibraryViewModel,
    onOpenDetails: (mediaId: String) -> Unit,
    onPlay: (PlayTarget) -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focus = rememberFocusMemory()
    var pendingRemoval by remember { mutableStateOf<Media?>(null) }
    var pendingConfirm by rememberSaveable { mutableStateOf<PendingConfirm?>(null) }

    // Initial focus on the selected tab; back from a title puts it on that title again.
    LaunchedEffect(Unit) { focus.restore() }

    val selectedState = when (state.tab) {
        LibraryTab.FAVORITES -> state.favorites
        LibraryTab.CONTINUE -> state.continueWatching
        LibraryTab.HISTORY -> state.history
        LibraryTab.RECENT -> state.recentlyViewed
    }
    LaunchedEffect(state.tab, selectedState) {
        if (selectedState is UiState.Empty || selectedState is UiState.Error) {
            // An emptied grid removes its focused card. Return D-pad focus to the selected tab.
            focus.restore()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = DarkFlixSpacing.ScreenVertical),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            text = stringResource(R.string.library_title),
            style = MaterialTheme.typography.headlineLarge,
            color = Bone,
            modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
        )
        Row(
            modifier = Modifier
                .padding(horizontal = DarkFlixSpacing.ScreenHorizontal)
                .focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LibraryTab.entries.forEach { tab ->
                DarkFlixChip(
                    text = tab.label,
                    selected = tab == state.tab,
                    onClick = { viewModel.selectTab(tab) },
                    modifier = Modifier.focusMemory(focus, "tab:${tab.name}", isDefault = tab == state.tab),
                )
            }
            when (state.tab) {
                LibraryTab.HISTORY -> if (state.history is UiState.Content) {
                    DarkFlixButton(stringResource(R.string.settings_clear_history), onClick = { pendingConfirm = PendingConfirm.CLEAR_HISTORY }, icon = Icons.Filled.Delete)
                }
                LibraryTab.RECENT -> if (state.recentlyViewed is UiState.Content) {
                    DarkFlixButton(stringResource(R.string.clear), onClick = { pendingConfirm = PendingConfirm.CLEAR_RECENT }, icon = Icons.Filled.Delete)
                }
                else -> Unit
            }
        }
        if (state.tab == LibraryTab.FAVORITES && state.favorites is UiState.Content) {
            Text(
                text = stringResource(R.string.library_long_press_hint),
                style = MaterialTheme.typography.labelMedium,
                color = Mist,
                modifier = Modifier.padding(horizontal = DarkFlixSpacing.ScreenHorizontal),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            when (state.tab) {
                LibraryTab.FAVORITES -> MediaTab(
                    focus = focus,
                    keyPrefix = "fav",
                    state = state.favorites,
                    emptyMessage = stringResource(R.string.library_empty_favorites),
                    onOpen = { media -> viewModel.open(media) { onOpenDetails(media.id) } },
                    onLongClick = { pendingRemoval = it },
                )
                LibraryTab.CONTINUE -> ProgressTab(
                    focus = focus,
                    keyPrefix = "continue",
                    state = state.continueWatching,
                    emptyMessage = stringResource(R.string.library_empty_continue),
                    onOpen = { item ->
                        val target = resolvePlayAction(item.media, listOf(item.progress)).target
                        viewModel.open(item.media) { onPlay(target) }
                    },
                )
                LibraryTab.HISTORY -> ProgressTab(
                    focus = focus,
                    keyPrefix = "history",
                    state = state.history,
                    emptyMessage = stringResource(R.string.library_empty_history),
                    onOpen = { item -> viewModel.open(item.media) { onOpenDetails(item.media.id) } },
                )
                LibraryTab.RECENT -> MediaTab(
                    focus = focus,
                    keyPrefix = "recent",
                    state = state.recentlyViewed,
                    emptyMessage = stringResource(R.string.library_empty_recent),
                    onOpen = { media -> viewModel.open(media) { onOpenDetails(media.id) } },
                )
            }
        }
    }

    pendingRemoval?.let { media ->
        ConfirmDialog(
            title = stringResource(R.string.library_remove_title),
            message = stringResource(R.string.library_remove_message, media.title),
            confirmLabel = stringResource(R.string.library_remove),
            onConfirm = { viewModel.removeFavorite(media) },
            onDismiss = { pendingRemoval = null },
        )
    }
    when (pendingConfirm) {
        PendingConfirm.CLEAR_HISTORY -> ConfirmDialog(
            title = stringResource(R.string.confirm_clear_history_title),
            message = stringResource(R.string.library_clear_history_message),
            confirmLabel = stringResource(R.string.clear),
            onConfirm = viewModel::clearHistory,
            onDismiss = { pendingConfirm = null },
        )
        PendingConfirm.CLEAR_RECENT -> ConfirmDialog(
            title = stringResource(R.string.library_clear_recent_title),
            message = stringResource(R.string.library_clear_recent_message),
            confirmLabel = stringResource(R.string.clear),
            onConfirm = viewModel::clearRecentlyViewed,
            onDismiss = { pendingConfirm = null },
        )
        null -> Unit
    }
}

@Composable
private fun MediaTab(
    focus: FocusMemory,
    keyPrefix: String,
    state: UiState<List<Media>>,
    emptyMessage: String,
    onOpen: (Media) -> Unit,
    onLongClick: ((Media) -> Unit)? = null,
) {
    TabState(state, emptyMessage) { items ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(DarkFlixSizes.PosterWidth + 8.dp),
            contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = DarkFlixFocus.GridInset),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
            modifier = Modifier
                .fillMaxSize()
                .focusRestorer(),
        ) {
            items(items, key = { it.id }) { media ->
                MediaPosterCard(
                    media = media,
                    onClick = { onOpen(media) },
                    onLongClick = onLongClick?.let { { it(media) } },
                    modifier = Modifier.focusMemory(focus, "$keyPrefix:${media.id}"),
                )
            }
        }
    }
}

@Composable
private fun ProgressTab(
    focus: FocusMemory,
    keyPrefix: String,
    state: UiState<List<ContinueWatchingItem>>,
    emptyMessage: String,
    onOpen: (ContinueWatchingItem) -> Unit,
) {
    TabState(state, emptyMessage) { items ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(DarkFlixSizes.LandscapeWidth + 8.dp),
            contentPadding = PaddingValues(horizontal = DarkFlixSpacing.ScreenHorizontal, vertical = DarkFlixFocus.GridInset),
            horizontalArrangement = Arrangement.spacedBy(DarkFlixSpacing.CardGap),
            verticalArrangement = Arrangement.spacedBy(DarkFlixSpacing.RowGap),
            modifier = Modifier
                .fillMaxSize()
                .focusRestorer(),
        ) {
            items(items, key = { it.media.id }) { item ->
                ContinueWatchingCard(
                    media = item.media,
                    progress = item.progress,
                    onClick = { onOpen(item) },
                    modifier = Modifier.focusMemory(focus, "$keyPrefix:${item.media.id}"),
                )
            }
        }
    }
}

@Composable
private fun <T> TabState(
    state: UiState<List<T>>,
    emptyMessage: String,
    content: @Composable (List<T>) -> Unit,
) {
    when (state) {
        UiState.Loading -> LoadingScreen()
        is UiState.Error -> FullScreenMessage(title = stringResource(R.string.library_unavailable), message = state.message)
        UiState.Empty -> FullScreenMessage(title = stringResource(R.string.library_empty_title), message = emptyMessage)
        is UiState.Content -> content(state.data)
    }
}
