package com.darkflix.tv.ui.details

import com.darkflix.tv.core.AppStrings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.PlayAction
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.resolvePlayAction
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Details screen state. [media] is shown as soon as the library knows it, then refreshed. */
data class DetailsUiState(
    val media: UiState<Media> = UiState.Loading,
    /** True while the providers are asked for richer details (cast, seasons...). */
    val refreshing: Boolean = false,
    /** Shown under the actions when the providers could not complete the details. */
    val metadataNote: String? = null,
    val isFavorite: Boolean = false,
    val progress: List<WatchProgress> = emptyList(),
    /** Display names of the providers that know the title. */
    val sourceNames: List<String> = emptyList(),
) {
    /** "Lecture" / "Reprendre S1 E3" and where it leads, once the title is known. */
    val playAction: PlayAction? get() = media.dataOrNull?.let { resolvePlayAction(it, progress) }
}

private data class LoadState(
    val media: UiState<Media> = UiState.Loading,
    val refreshing: Boolean = false,
    val metadataNote: String? = null,
)

/**
 * Loads a title by id from the library (it was registered before navigating here), marks it as
 * viewed, then asks the providers for full details and remembers the richer result.
 */
class DetailsViewModel(
    private val mediaId: String,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
) : ViewModel() {

    private val load = MutableStateFlow(LoadState())
    private val providerNames = providerManager.allProviders.associate { it.id to it.displayName }
    private var job: Job? = null

    val uiState: StateFlow<DetailsUiState> = combine(
        load,
        library.isFavorite(mediaId).catch { emit(false) },
        library.progressForMedia(mediaId).catch { emit(emptyList()) },
    ) { state, favorite, progress ->
        val media = state.media.dataOrNull
        DetailsUiState(
            media = state.media,
            refreshing = state.refreshing,
            metadataNote = state.metadataNote,
            isFavorite = favorite,
            progress = progress,
            sourceNames = media?.sources.orEmpty().mapNotNull { providerNames[it.providerId] }.distinct(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DetailsUiState())

    init {
        reload()
    }

    /** Loads the title again (error state "Réessayer"). */
    fun reload() {
        job?.cancel()
        job = viewModelScope.launch {
            load.value = LoadState()
            val known = attempt { library.media(mediaId) }.getOrNull()
            if (known == null) {
                load.value = LoadState(UiState.Error(MISSING_MESSAGE))
                return@launch
            }
            // Viewing a title counts even when the providers fail afterwards.
            attempt { library.markViewed(known) }
            load.value = LoadState(UiState.Content(known), refreshing = true)
            load.value = refreshed(known)
        }
    }

    /** Adds or removes the title from "Ma liste". */
    fun toggleFavorite() {
        val media = load.value.media.dataOrNull ?: return
        viewModelScope.launch { attempt { library.toggleFavorite(media) } }
    }

    private suspend fun refreshed(known: Media): LoadState {
        val result = attempt { providerManager.details(known) }
        return when (val details = result.getOrNull()) {
            is ProviderResult.Success -> {
                attempt { library.remember(details.value) }
                LoadState(UiState.Content(details.value))
            }
            is ProviderResult.Failure -> LoadState(UiState.Content(known), metadataNote = incompleteNote(details.error.message))
            ProviderResult.Unsupported -> LoadState(UiState.Content(known))
            null -> LoadState(UiState.Content(known), metadataNote = incompleteNote(GENERIC_ERROR_MESSAGE))
        }
    }

    companion object {
        val MISSING_MESSAGE: String get() = AppStrings.get(Texts.title_missing)
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        private fun incompleteNote(message: String) = AppStrings.get(Texts.details_incomplete, message)
    }
}
