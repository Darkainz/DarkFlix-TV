package com.darkflix.tv.ui.browse

import com.darkflix.tv.core.AppStrings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.UiState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Full grid of one [CatalogSection] ("Voir tout", and the Films / Séries / Animes rail entries). */
class BrowseViewModel(
    private val sectionName: String,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
) : ViewModel() {

    private val section: CatalogSection? = CatalogSection.entries.firstOrNull { it.name == sectionName }
    private val state = MutableStateFlow<UiState<List<Media>>>(UiState.Loading)
    val uiState: StateFlow<UiState<List<Media>>> = state.asStateFlow()
    private var job: Job? = null

    init {
        load(forceRefresh = false)
    }

    fun retry() = load(forceRefresh = true)

    /** Registers [media] in the library so the details screen can load it by id, then navigates. */
    fun open(media: Media, navigate: () -> Unit) {
        viewModelScope.launch {
            library.remember(media)
            navigate()
        }
    }

    private fun load(forceRefresh: Boolean) {
        val target = section ?: run {
            state.value = UiState.Error(AppStrings.get(Texts.browse_unknown_section))
            return
        }
        job?.cancel()
        job = viewModelScope.launch {
            state.value = UiState.Loading
            state.value = try {
                val result = providerManager.catalog(target, forceRefresh)
                when {
                    result.items.isNotEmpty() -> UiState.Content(result.items)
                    result.failures.isNotEmpty() -> UiState.Error(result.failures.values.first().message)
                    else -> UiState.Empty
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                UiState.Error(GENERIC_ERROR_MESSAGE)
            }
        }
    }
}
