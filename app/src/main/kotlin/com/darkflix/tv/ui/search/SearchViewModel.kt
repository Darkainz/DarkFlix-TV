package com.darkflix.tv.ui.search

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.SearchProgress
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Type filter chips of the search screen. */
enum class SearchFilter(@param:StringRes private val labelRes: Int, val types: Set<MediaType>) {
    ALL(R.string.search_filter_all, MediaType.entries.toSet()),
    MOVIES(R.string.search_filter_movies, setOf(MediaType.MOVIE)),
    SERIES(R.string.search_filter_series, setOf(MediaType.SERIES)),
    ANIME(R.string.search_filter_anime, setOf(MediaType.ANIME)),
    DOCUMENTARIES(R.string.search_filter_documentaries, setOf(MediaType.DOCUMENTARY)),
    CARTOONS(R.string.search_filter_cartoons, setOf(MediaType.CARTOON)),
    ;

    val label: String get() = AppStrings.get(labelRes)
}

/** Phase of the result area. */
sealed interface SearchPhase {
    /** Query too short: recent searches are shown. */
    data object Idle : SearchPhase

    /** Providers are answering; [pending] of [total] sources still running. */
    data class Searching(val total: Int, val pending: Int) : SearchPhase

    data object Done : SearchPhase

    /** No provider can search with the current filter. */
    data object NoProviders : SearchPhase
}

/** A search result with the display names of the providers that know it. */
data class SearchResultUi(val media: Media, val sourceNames: List<String>)

data class SearchUiState(
    val query: String = "",
    val filter: SearchFilter = SearchFilter.ALL,
    val phase: SearchPhase = SearchPhase.Idle,
    val results: List<SearchResultUi> = emptyList(),
    /** "Kitsu : La source ne répond pas." for each provider that failed for a technical reason. */
    val failureNotes: List<String> = emptyList(),
    /**
     * One note per provider that refused its token or key ("TMDB : jeton refusé ou invalide — vérifiez
     * la configuration dans Réglages."). Kept apart from [failureNotes]: the user has to act on these.
     */
    val authNotes: List<String> = emptyList(),
    val recentSearches: List<String> = emptyList(),
) {
    /** Search finished and found nothing. */
    val isEmpty: Boolean get() = phase == SearchPhase.Done && results.isEmpty()
}

/**
 * "TMDB : jeton refusé ou invalide — vérifiez la configuration dans Réglages." The wording comes from the
 * error (token or API key); no response body, token or URL is ever part of it.
 */
internal fun unauthorizedNote(providerName: String, error: ProviderError): String {
    val reason = error.message.trim().trimEnd('.').replaceFirstChar { it.lowercase() }
    return AppStrings.get(R.string.search_unauthorized, providerName, reason)
}

private data class ResultsState(
    val phase: SearchPhase = SearchPhase.Idle,
    val results: List<SearchResultUi> = emptyList(),
    val failureNotes: List<String> = emptyList(),
    val authNotes: List<String> = emptyList(),
)

/**
 * Global search across every enabled provider. The query lives here (survives back navigation),
 * is debounced, and results arrive progressively as each provider answers.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class SearchViewModel(
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    private val debounceMillis: Long = DEBOUNCE_MILLIS,
) : ViewModel() {

    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(SearchFilter.ALL)
    private val providerNames: Map<String, String> = providerManager.allProviders.associate { it.id to it.displayName }

    private val results = combine(query, filter) { q, f -> q.trim() to f }
        .debounce { (q, _) -> if (q.length < ProviderManager.MIN_QUERY_LENGTH) 0L else debounceMillis }
        .distinctUntilChanged()
        .flatMapLatest { (q, f) ->
            if (q.length < ProviderManager.MIN_QUERY_LENGTH) flowOf(ResultsState()) else search(q, f)
        }

    val uiState: StateFlow<SearchUiState> = combine(
        query,
        filter,
        results.onStart { emit(ResultsState()) },
        library.recentSearches(RECENT_LIMIT).catch { emit(emptyList()) },
    ) { q, f, r, recents ->
        SearchUiState(
            query = q,
            filter = f,
            phase = r.phase,
            results = r.results,
            failureNotes = r.failureNotes,
            authNotes = r.authNotes,
            recentSearches = recents,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), SearchUiState())

    /** Current query, also exposed directly so the text field never lags behind typing. */
    val queryText: StateFlow<String> = query.asStateFlow()

    fun onQueryChange(value: String) {
        query.value = value.take(MAX_QUERY_LENGTH)
    }

    fun onFilterChange(value: SearchFilter) {
        filter.value = value
    }

    /** Fills the field with a recent search. */
    fun useRecent(value: String) {
        query.value = value
    }

    /** Keyboard "Rechercher": remembers the query in the recent searches. */
    fun submit() {
        val q = query.value.trim()
        if (q.length >= ProviderManager.MIN_QUERY_LENGTH) viewModelScope.launch { library.recordSearch(q) }
    }

    fun clearRecentSearches() {
        viewModelScope.launch { library.clearSearchHistory() }
    }

    /** Records the query, registers [media] so the details screen can load it, then navigates. */
    fun open(media: Media, navigate: () -> Unit) {
        viewModelScope.launch {
            val q = query.value.trim()
            if (q.length >= ProviderManager.MIN_QUERY_LENGTH) library.recordSearch(q)
            library.remember(media)
            navigate()
        }
    }

    private fun search(q: String, f: SearchFilter) = flow {
        var total = 0
        providerManager.search(q, f.types).collect { progress ->
            if (total == 0) total = progress.pendingProviders.size
            emit(progress.toResults(total))
        }
    }.catch { emit(ResultsState(SearchPhase.Done, failureNotes = listOf(AppStrings.get(R.string.search_failed)))) }

    private fun SearchProgress.toResults(total: Int): ResultsState = ResultsState(
        phase = when {
            noProviders -> SearchPhase.NoProviders
            done -> SearchPhase.Done
            else -> SearchPhase.Searching(total = total, pending = pendingProviders.size)
        },
        results = results.map { media ->
            SearchResultUi(media, media.sources.mapNotNull { providerNames[it.providerId] }.distinct())
        },
        failureNotes = failures.filterValues { it !is ProviderError.Unauthorized }
            .map { (id, error) -> AppStrings.get(R.string.provider_failure, providerNames[id] ?: id, error.message) },
        authNotes = failures.filterValues { it is ProviderError.Unauthorized }
            .map { (id, error) -> unauthorizedNote(providerNames[id] ?: id, error) },
    )

    companion object {
        const val DEBOUNCE_MILLIS = 350L
        private const val RECENT_LIMIT = 10
        private const val MAX_QUERY_LENGTH = 100
        private const val STOP_TIMEOUT_MILLIS = 5_000L
    }
}
