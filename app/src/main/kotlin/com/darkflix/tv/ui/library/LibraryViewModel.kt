package com.darkflix.tv.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.LibraryTab
import com.darkflix.tv.data.library.ContinueWatchingItem
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.toUiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The four library tabs, each with its own state. */
data class LibraryUiState(
    val tab: LibraryTab = LibraryTab.FAVORITES,
    val favorites: UiState<List<Media>> = UiState.Loading,
    val continueWatching: UiState<List<ContinueWatchingItem>> = UiState.Loading,
    val history: UiState<List<ContinueWatchingItem>> = UiState.Loading,
    val recentlyViewed: UiState<List<Media>> = UiState.Loading,
)

/** "Bibliothèque": favorites, titles in progress, playback history and recently viewed titles. */
class LibraryViewModel(
    initialTab: LibraryTab,
    private val library: LibraryRepository,
) : ViewModel() {

    private val tab = MutableStateFlow(initialTab)

    val uiState: StateFlow<LibraryUiState> = combine(
        tab,
        library.favorites.asUiState(),
        library.continueWatching.asUiState(),
        library.history.asUiState(),
        library.recentlyViewed().asUiState(),
    ) { selected, favorites, continuing, history, recent ->
        LibraryUiState(selected, favorites, continuing, history, recent)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), LibraryUiState(tab = initialTab))

    fun selectTab(value: LibraryTab) {
        tab.value = value
    }

    /** Removes [media] from "Ma liste" (no-op when it is not a favorite any more). */
    fun removeFavorite(media: Media) {
        viewModelScope.launch {
            attempt {
                // toggleFavorite reads the database, so a double removal never re-adds the title.
                if (library.isFavoriteNow(media.id)) library.toggleFavorite(media)
            }
        }
    }

    /** Clears the playback history (also empties "Continuer à regarder"). */
    fun clearHistory() {
        viewModelScope.launch { attempt { library.clearHistory() } }
    }

    fun clearRecentlyViewed() {
        viewModelScope.launch { attempt { library.clearRecentlyViewed() } }
    }

    /** Registers [media] before navigating, so the destination can load it by id. */
    fun open(media: Media, navigate: () -> Unit) {
        viewModelScope.launch {
            attempt { library.remember(media) }
            navigate()
        }
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        fun <T> Flow<List<T>>.asUiState(): Flow<UiState<List<T>>> =
            map { it.toUiState() }
                .onStart { emit(UiState.Loading) }
                .catch { emit(UiState.Error(GENERIC_ERROR_MESSAGE)) }

        suspend fun LibraryRepository.isFavoriteNow(mediaId: String): Boolean =
            mediaId in favoriteIds.first()
    }
}
