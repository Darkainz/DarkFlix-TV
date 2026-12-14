package com.darkflix.tv.ui.episodes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.nextEpisodeToWatch
import com.darkflix.tv.ui.components.toUiState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Episodes screen state: the title, its seasons, and the episodes of the selected season. */
data class EpisodesUiState(
    val media: UiState<Media> = UiState.Loading,
    val selectedSeasonId: String? = null,
    /** Episodes per season id; a season absent from the map has not been requested yet. */
    val episodes: Map<String, UiState<List<Episode>>> = emptyMap(),
    val progress: List<WatchProgress> = emptyList(),
) {
    val seasons: List<Season> get() = media.dataOrNull?.seasons.orEmpty()

    val selectedSeason: Season? get() = seasons.firstOrNull { it.id == selectedSeasonId }

    val selectedEpisodes: UiState<List<Episode>> get() = selectedSeasonId?.let { episodes[it] } ?: UiState.Loading

    /** The episode that gets the initial focus: the next one to watch in the selected season. */
    val nextEpisodeId: String? get() =
        selectedEpisodes.dataOrNull?.let { nextEpisodeToWatch(it, selectedSeason, progress)?.id }
}

private data class EpisodesLoad(
    val media: UiState<Media> = UiState.Loading,
    val selectedSeasonId: String? = null,
    val episodes: Map<String, UiState<List<Episode>>> = emptyMap(),
)

/**
 * Seasons and episodes of a series. Episodes are loaded on demand, one season at a time, each with its
 * own loading/error/retry state. Loaded episodes are written back to the library so the source picker
 * can find an episode by id.
 */
class EpisodesViewModel(
    private val mediaId: String,
    private val initialSeasonId: String?,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
) : ViewModel() {

    private val load = MutableStateFlow(EpisodesLoad())
    private val seasonJobs = mutableMapOf<String, Job>()
    private var mediaJob: Job? = null

    val uiState: StateFlow<EpisodesUiState> = combine(
        load,
        library.progressForMedia(mediaId).catch { emit(emptyList()) },
    ) { state, progress ->
        EpisodesUiState(state.media, state.selectedSeasonId, state.episodes, progress)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), EpisodesUiState())

    init {
        reload()
    }

    /** Loads the title and its seasons again. */
    fun reload() {
        mediaJob?.cancel()
        seasonJobs.values.forEach { it.cancel() }
        seasonJobs.clear()
        mediaJob = viewModelScope.launch {
            load.value = EpisodesLoad()
            val known = attempt { library.media(mediaId) }.getOrNull()
            if (known == null) {
                load.value = EpisodesLoad(UiState.Error(MISSING_MESSAGE))
                return@launch
            }
            val media = if (known.seasons.isNotEmpty()) known else withSeasons(known) ?: run {
                load.value = EpisodesLoad(UiState.Error(SEASONS_ERROR_MESSAGE))
                return@launch
            }
            if (media.seasons.isEmpty()) {
                load.value = EpisodesLoad(UiState.Empty)
                return@launch
            }
            val initial = media.seasons.firstOrNull { it.id == initialSeasonId } ?: defaultSeason(media.seasons)
            load.value = EpisodesLoad(UiState.Content(media), initial.id)
            loadSeason(initial, forceRefresh = false)
        }
    }

    /** Selects a season tab, loading its episodes the first time. */
    fun selectSeason(seasonId: String) {
        val season = currentSeasons().firstOrNull { it.id == seasonId } ?: return
        load.update { it.copy(selectedSeasonId = seasonId) }
        val current = load.value.episodes[seasonId]
        if (current == null || current is UiState.Error) loadSeason(season, forceRefresh = false)
    }

    /** Retries the selected season. */
    fun retrySeason() {
        val selected = load.value.selectedSeasonId
        val season = currentSeasons().firstOrNull { it.id == selected } ?: return
        loadSeason(season, forceRefresh = true)
    }

    private fun loadSeason(season: Season, forceRefresh: Boolean) {
        if (!forceRefresh && season.episodes.isNotEmpty()) {
            setEpisodes(season.id, UiState.Content(season.episodes))
            return
        }
        val media = load.value.media.dataOrNull ?: return
        seasonJobs[season.id]?.cancel()
        seasonJobs[season.id] = viewModelScope.launch {
            setEpisodes(season.id, UiState.Loading)
            val result = attempt { providerManager.episodes(media, season) }.getOrNull()
            val state: UiState<List<Episode>> = when (result) {
                is ProviderResult.Success -> result.value.toUiState()
                is ProviderResult.Failure -> UiState.Error(result.error.message)
                ProviderResult.Unsupported -> UiState.Empty
                null -> UiState.Error(GENERIC_ERROR_MESSAGE)
            }
            setEpisodes(season.id, state)
            state.dataOrNull?.let { rememberEpisodes(season.id, it) }
        }
    }

    private fun currentSeasons(): List<Season> = load.value.media.dataOrNull?.seasons.orEmpty()

    private fun setEpisodes(seasonId: String, state: UiState<List<Episode>>) {
        load.update { it.copy(episodes = it.episodes + (seasonId to state)) }
    }

    /** Stores loaded episodes in the title, in memory and in the library. */
    private suspend fun rememberEpisodes(seasonId: String, episodes: List<Episode>) {
        val media = load.value.media.dataOrNull ?: return
        val updated = media.copy(
            seasons = media.seasons.map { if (it.id == seasonId) it.copy(episodes = episodes) else it },
        )
        load.update { it.copy(media = UiState.Content(updated)) }
        attempt { library.remember(updated) }
    }

    /** Asks the providers for the seasons of a title restored without them (after process death). */
    private suspend fun withSeasons(media: Media): Media? {
        val result = attempt { providerManager.details(media) }.getOrNull()
        val details = (result as? ProviderResult.Success)?.value ?: return if (result is ProviderResult.Failure) null else media
        attempt { library.remember(details) }
        return details
    }

    companion object {
        const val MISSING_MESSAGE = "Ce titre n’est plus disponible. Revenez en arrière et ouvrez-le à nouveau."
        const val SEASONS_ERROR_MESSAGE = "Impossible de charger les saisons."
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        /** First regular season (number > 0), specials only when nothing else exists. */
        fun defaultSeason(seasons: List<Season>): Season = seasons.firstOrNull { it.number > 0 } ?: seasons.first()
    }
}
