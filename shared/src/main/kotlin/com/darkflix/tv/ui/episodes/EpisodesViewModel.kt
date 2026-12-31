package com.darkflix.tv.ui.episodes

import com.darkflix.tv.core.AppStrings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.NoticeCenter
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadProbe
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadQualityUiState
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.EnqueueResult
import com.darkflix.tv.download.languageKey
import com.darkflix.tv.download.orderLanguages
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.nextEpisodeToWatch
import com.darkflix.tv.ui.components.toUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Episodes screen state: the title, its seasons, and the episodes of the selected season. */
data class EpisodesUiState(
    val media: UiState<Media> = UiState.Loading,
    val selectedSeasonId: String? = null,
    /** Episodes per season id; a season absent from the map has not been requested yet. */
    val episodes: Map<String, UiState<List<Episode>>> = emptyMap(),
    val progress: List<WatchProgress> = emptyList(),
    /** Offline downloads of this title (episodes already queued, downloading or kept on the device). */
    val downloads: List<DownloadItem> = emptyList(),
    /** True while the user picks episodes to download. */
    val selectionMode: Boolean = false,
    val selectedEpisodeIds: Set<String> = emptySet(),
    /** Latest answer to a download request (queued, already present or why it failed). */
    val downloadMessage: String? = null,
    /** "Choose quality" dialog: probing the providers, then the resolutions really available. */
    val downloadDialog: DownloadQualityUiState? = null,
) {
    val seasons: List<Season> get() = media.dataOrNull?.seasons.orEmpty()

    val selectedSeason: Season? get() = seasons.firstOrNull { it.id == selectedSeasonId }

    val selectedEpisodes: UiState<List<Episode>> get() = selectedSeasonId?.let { episodes[it] } ?: UiState.Loading

    /** The episode that gets the initial focus: the next one to watch in the selected season. */
    val nextEpisodeId: String? get() =
        selectedEpisodes.dataOrNull?.let { nextEpisodeToWatch(it, selectedSeason, progress)?.id }

    val selectedCount: Int get() = selectedEpisodeIds.size

    /** The download row of [episodeId], when it was queued, is downloading or is kept on the device. */
    fun downloadFor(episodeId: String): DownloadItem? = downloads.firstOrNull { it.episodeId == episodeId }
}

private data class EpisodesLoad(
    val media: UiState<Media> = UiState.Loading,
    val selectedSeasonId: String? = null,
    val episodes: Map<String, UiState<List<Episode>>> = emptyMap(),
)

private data class DownloadSelection(
    val mode: Boolean = false,
    val selected: Set<String> = emptySet(),
    val message: String? = null,
    val dialog: DownloadQualityUiState? = null,
)

/**
 * Episodes waiting for the quality dialog to close. [probes] holds the latest probe of each episode
 * (the first episode streams partial results so its language shows up before its resolution);
 * [extraLanguages] remembers the language picked for episodes that lack the main [language].
 */
private data class PendingDownload(
    val episodes: List<Episode>,
    val probes: Map<String, DownloadProbe>,
    val clearSelection: Boolean,
    val probing: Boolean = false,
    val language: String? = null,
    val extraLanguages: Map<String, String> = emptyMap(),
)

/**
 * Seasons and episodes of a series. Episodes are loaded on demand, one season at a time, each with its
 * own loading/error/retry state. Loaded episodes are written back to the library so the source picker
 * can find an episode by id. A season can be downloaded as a whole, or single episodes picked in
 * selection mode: the providers are probed first and the dialog only offers real resolutions.
 */
class EpisodesViewModel(
    private val mediaId: String,
    private val initialSeasonId: String?,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    private val downloads: DownloadRepository = DownloadRepository.unavailable(),
    /** Scope of queued episode batches so leaving the screen does not interrupt them. */
    private val workScope: CoroutineScope? = null,
    private val notices: NoticeCenter? = null,
    /** Last language explicitly chosen by the user, preselected in the download dialog. */
    private val downloadLanguage: DownloadLanguagePreference = DownloadLanguagePreference(),
) : ViewModel() {

    private val load = MutableStateFlow(EpisodesLoad())
    private val selection = MutableStateFlow(DownloadSelection())
    private val seasonJobs = mutableMapOf<String, Job>()
    private var mediaJob: Job? = null
    private var probeJob: Job? = null
    private var pendingDownload: PendingDownload? = null
    private var pendingConfirmQuality: DownloadQuality? = null

    val uiState: StateFlow<EpisodesUiState> = combine(
        load,
        library.progressForMedia(mediaId).catch { emit(emptyList()) },
        downloads.downloadsForMedia(mediaId).catch { emit(emptyList()) },
        selection,
    ) { state, progress, downloadRows, picked ->
        EpisodesUiState(
            media = state.media,
            selectedSeasonId = state.selectedSeasonId,
            episodes = state.episodes,
            progress = progress,
            downloads = downloadRows,
            selectionMode = picked.mode,
            selectedEpisodeIds = picked.selected,
            downloadMessage = picked.message,
            downloadDialog = picked.dialog,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), EpisodesUiState())

    init {
        reload()
    }

    /** Loads the title and its seasons again. */
    fun reload() {
        mediaJob?.cancel()
        seasonJobs.values.forEach { it.cancel() }
        seasonJobs.clear()
        clearProbe()
        selection.value = DownloadSelection()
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
        if (load.value.selectedSeasonId != seasonId) {
            clearProbe()
            selection.value = DownloadSelection()
        }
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

    /** Enters or leaves the episode selection mode; leaving clears the picked episodes. */
    fun setSelectionMode(enabled: Boolean) {
        selection.value = if (enabled) {
            selection.value.copy(mode = true, message = null)
        } else {
            selection.value.copy(mode = false, selected = emptySet(), message = null)
        }
    }

    /** Picks or unpicks an episode while in selection mode. */
    fun toggleSelection(episodeId: String) {
        selection.update { current ->
            if (!current.mode) return@update current
            val picked = if (episodeId in current.selected) current.selected - episodeId else current.selected + episodeId
            current.copy(selected = picked, message = null)
        }
    }

    /** Selects every loaded episode of the season, or clears them all when they already are. */
    fun toggleSelectAll() {
        val loaded = selectedEpisodesLoaded().orEmpty()
        selection.update { current ->
            if (!current.mode || loaded.isEmpty()) return@update current
            val allIds = loaded.map { it.id }.toSet()
            val next = if (allIds.all { it in current.selected }) emptySet() else allIds
            current.copy(selected = next, message = null)
        }
    }

    /** Probes every provider for the selected season, then opens the quality dialog. */
    fun requestSeasonDownload() {
        val episodes = selectedEpisodesLoaded() ?: return
        startProbe(episodes, clearSelection = false)
    }

    /** Probes every provider for the picked episodes, then opens the quality dialog. */
    fun requestSelectedDownload() {
        val picked = selection.value.selected
        if (picked.isEmpty()) return
        val episodes = selectedEpisodesLoaded()?.filter { it.id in picked } ?: return
        startProbe(episodes, clearSelection = true)
    }

    /** Closes the quality dialog and forgets the probe it was built from. */
    fun dismissDownloadDialog() {
        clearProbe()
        selection.update { it.copy(dialog = null) }
    }

    /**
     * Picks the language track in the open download dialog. For a multi-episode download, once the
     * main language is known, episodes that do not offer it are asked their own language first;
     * resolutions are only listed when every episode has a language (or has no language track).
     */
    fun selectDownloadLanguage(language: String) {
        val pending = pendingDownload ?: return
        val dialog = selection.value.dialog ?: return
        if (dialog.preparing) return
        if (dialog.askingMissingLanguage) {
            val actual = dialog.missingLanguageOptions.firstOrNull { languageKey(it) == languageKey(language) } ?: return
            val missing = pending.episodes.filter { episode ->
                val probe = pending.probes[episode.id] ?: return@filter false
                probe.languages.isNotEmpty() &&
                    episodeAssignedLanguage(episode, pending, dialog.selectedLanguage) == null &&
                    probe.languages.any { languageKey(it) == languageKey(actual) }
            }.map { it.id }.toSet()
            if (missing.isEmpty()) return
            updatePending(pending.copy(extraLanguages = pending.extraLanguages + missing.associateWith { actual }))
            return
        }
        val actual = dialog.languages.firstOrNull { languageKey(it) == languageKey(language) } ?: return
        updatePending(pending.copy(language = actual, extraLanguages = emptyMap()))
    }

    /**
     * Queues the pending season or selection at the [quality] picked in the dialog, in the language
     * explicitly selected there (or one chosen per episode when languages differ). Does nothing
     * while a language still has to be chosen; a confirm clicked while other episodes are still
     * probing is applied as soon as their languages are known.
     */
    fun confirmDownload(quality: DownloadQuality) {
        val pending = pendingDownload ?: return
        val dialog = selection.value.dialog ?: return
        if (dialog.preparing || dialog.askingMissingLanguage) return
        val languages = allLanguagesOf(pending)
        val main = dialog.selectedLanguage
        if (languages.isNotEmpty() && main == null) return
        if (pending.probing) {
            // Confirm right away when the chosen language already has a resolved candidate for every
            // probed episode; defer only while the selection itself is still being resolved.
            val readyNow = pending.episodes.all { episode ->
                val probe = pending.probes[episode.id]
                probe == null || probe.languages.isEmpty() ||
                    (main != null && probe.optionsFor(main).isNotEmpty())
            }
            if (!readyNow) {
                pendingConfirmQuality = quality
                return
            }
        }
        val assigned = mutableMapOf<String, String?>()
        for (episode in pending.episodes) {
            val probe = pending.probes[episode.id]
            if (probe == null) {
                // Episode not probed within the bounded season window: resolve it at enqueue time.
                assigned[episode.id] = if (languages.isEmpty()) null else main
            } else if (probe.languages.isEmpty()) {
                assigned[episode.id] = null
            } else {
                assigned[episode.id] = episodeAssignedLanguage(episode, pending, main) ?: return
            }
        }
        if (languages.isNotEmpty() && main != null) downloadLanguage.remember(main)
        val probes = pending.probes
        val episodes = pending.episodes
        val clearSelection = pending.clearSelection
        clearProbe()
        selection.update { it.copy(dialog = null) }
        enqueueEpisodes(episodes, quality, clearSelection, probes, assigned)
    }

    /** Queues every loaded episode of the selected season at [quality] without a prior probe. */
    fun downloadSeason(quality: DownloadQuality, language: String? = null) {
        val episodes = selectedEpisodesLoaded() ?: return
        enqueueEpisodes(episodes, quality, clearSelection = false, language = language)
    }

    /** Queues the picked episodes of the selected season at [quality], then leaves selection mode. */
    fun downloadSelected(quality: DownloadQuality, language: String? = null) {
        val picked = selection.value.selected
        if (picked.isEmpty()) return
        val episodes = selectedEpisodesLoaded()?.filter { it.id in picked } ?: return
        enqueueEpisodes(episodes, quality, clearSelection = true, language = language)
    }

    private fun selectedEpisodesLoaded(): List<Episode>? {
        val loaded = load.value.selectedSeasonId?.let { load.value.episodes[it] }?.dataOrNull ?: return null
        return loaded.takeIf { it.isNotEmpty() }
    }

    private fun startProbe(episodes: List<Episode>, clearSelection: Boolean) {
        val media = load.value.media.dataOrNull ?: return
        val season = load.value.selectedSeasonId?.let { id -> currentSeasons().firstOrNull { it.id == id } } ?: return
        val targets = episodes.distinctBy { it.id }
        if (targets.isEmpty()) return
        clearProbe()
        selection.update { it.copy(dialog = DownloadQualityUiState(preparing = true), message = null) }
        pendingDownload = PendingDownload(targets, emptyMap(), clearSelection, probing = true)
        probeJob = viewModelScope.launch {
            val first = targets.first()
            // Bound concurrency: probing a whole season in parallel saturates provider HTTP pools and the
            // WebView capture bridge, which used to make tagged VF routes miss their collection window.
            // A hard overall budget keeps the dialog loading short: episodes still unprobed at the budget
            // stay selected and are resolved on demand when confirming.
            kotlinx.coroutines.coroutineScope {
                val probePermits = Semaphore(MAX_CONCURRENT_EPISODE_PROBES)
                val jobs = targets.mapIndexed { index, episode ->
                    async {
                        probePermits.withPermit {
                            episode.id to attempt {
                                if (index == 0) {
                                    downloads.probe(media, season, episode, providerManager) { partial ->
                                        applyPartialProbe(first.id, partial)
                                    }
                                } else {
                                    downloads.probe(media, season, episode, providerManager)
                                }
                            }.getOrNull()
                        }
                    }
                }
                kotlinx.coroutines.withTimeoutOrNull(SEASON_PROBE_TOTAL_MILLIS) {
                    for (job in jobs) {
                        val (episodeId, probe) = job.await()
                        val current = pendingDownload ?: return@withTimeoutOrNull
                        if (probe != null && !probe.isEmpty) {
                            applyPartialProbe(episodeId, probe)
                        } else {
                            // The final answer is empty: never keep an earlier partial snapshot whose
                            // candidates are still flagged pending (that froze the spinner forever).
                            val next = current.copy(probes = current.probes - episodeId)
                            pendingDownload = next
                            selection.update { it.copy(dialog = buildDownloadDialog(next) ?: DownloadQualityUiState(preparing = true)) }
                        }
                    }
                }
                jobs.forEach { it.cancel() }
            }
            val current = pendingDownload ?: return@launch
            // Any snapshot left from an interrupted probe must not keep pending candidates alive.
            val settledProbes = current.probes.mapValues { it.value.settled() }.filterValues { !it.isEmpty }
            val settled = current.copy(probes = settledProbes, probing = false)
            val dialog = buildDownloadDialog(settled)
            if (settled.probes.isEmpty() || dialog == null) {
                pendingDownload = null
                pendingConfirmQuality = null
                selection.update {
                    it.copy(dialog = null, message = AppStrings.get(Texts.download_no_source))
                }
            } else {
                pendingDownload = settled
                selection.update { it.copy(dialog = dialog) }
                val requested = pendingConfirmQuality
                pendingConfirmQuality = null
                if (requested != null) confirmDownload(requested)
            }
        }
    }

    private fun applyPartialProbe(episodeId: String, probe: DownloadProbe) {
        val current = pendingDownload ?: return
        if (!current.probing) return
        val next = current.copy(probes = current.probes + (episodeId to probe))
        val dialog = buildDownloadDialog(next) ?: return
        pendingDownload = next
        selection.update { it.copy(dialog = dialog) }
    }

    private fun updatePending(pending: PendingDownload) {
        val dialog = buildDownloadDialog(pending) ?: return
        pendingDownload = pending
        selection.update { it.copy(dialog = dialog) }
    }

    /** All language tracks offered by the probed episodes, in display order. */
    private fun allLanguagesOf(pending: PendingDownload): List<String> =
        orderLanguages(pending.episodes.flatMap { episode -> pending.probes[episode.id]?.languages.orEmpty() })

    private fun canonicalLanguage(languages: Collection<String>, language: String?): String? {
        val wanted = language?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return languages.firstOrNull { languageKey(it) == languageKey(wanted) }
    }

    /** Language assigned to [episode]: the main one when offered, else its own picked language. */
    private fun episodeAssignedLanguage(episode: Episode, pending: PendingDownload, main: String?): String? {
        val probe = pending.probes[episode.id] ?: return null
        if (probe.languages.isEmpty()) return null
        if (main != null && probe.languages.any { languageKey(it) == languageKey(main) }) return main
        val extra = pending.extraLanguages[episode.id] ?: return null
        return probe.languages.firstOrNull { languageKey(it) == languageKey(extra) }
    }

    /**
     * Dialog state for the probed episodes: first the language to download in (union of every
     * episode's tracks, saved preference preselected), then one language pick for the episodes that
     * lack it, then the resolutions offered by the assigned languages.
     */
    private fun buildDownloadDialog(pending: PendingDownload): DownloadQualityUiState? {
        val probed = pending.episodes.mapNotNull { episode ->
            pending.probes[episode.id]?.takeIf { !it.isEmpty }?.let { episode to it }
        }
        if (probed.isEmpty()) return null
        val languages = orderLanguages(probed.flatMap { (_, probe) -> probe.languages })
        if (languages.isEmpty()) {
            val heights = probed.flatMap { (_, probe) -> probe.optionsFor(null).mapNotNull { it.height } }
                .distinct()
                .sortedDescending()
            val options = listOf(DownloadQuality.BEST) + heights.map { DownloadQuality(it) }
            return DownloadQualityUiState(
                options = options,
                probingQuality = pending.probing || probed.any { (_, probe) -> probe.hasPending(null) },
                estimates = totalEstimates(pending, options, main = null),
                freeBytes = downloads.availableBytes(),
            )
        }
        val explicit = canonicalLanguage(languages, pending.language)
        val main = explicit ?: if (pending.language == null) canonicalLanguage(languages, downloadLanguage.language) else null
        if (main == null) {
            return DownloadQualityUiState(
                languages = languages,
                selectedLanguage = null,
                options = emptyList(),
            )
        }
        val unassigned = probed.filter { (episode, probe) ->
            probe.languages.isNotEmpty() && episodeAssignedLanguage(episode, pending, main) == null
        }
        if (unassigned.isNotEmpty()) {
            return DownloadQualityUiState(
                languages = languages,
                selectedLanguage = main,
                options = emptyList(),
                probingQuality = pending.probing || unassigned.any { (_, probe) -> probe.hasPending(null) },
                missingLanguageEpisodes = unassigned.map { it.first.number }.sorted(),
                missingLanguageOptions = orderLanguages(unassigned.flatMap { (_, probe) -> probe.languages }),
            )
        }
        val langChoices = probed.flatMap { (episode, probe) ->
            probe.optionsFor(episodeAssignedLanguage(episode, pending, main))
        }
        val heights = langChoices.mapNotNull { it.height }.distinct().sortedDescending()
        val hasUnknownHeight = langChoices.any { it.unknown }
        val options = listOf(DownloadQuality.BEST) + heights.map { DownloadQuality(it) } +
            if (hasUnknownHeight) listOf(DownloadQuality.UNKNOWN) else emptyList()
        return DownloadQualityUiState(
            languages = languages,
            selectedLanguage = main,
            options = options,
            estimates = totalEstimates(pending, options, main),
            freeBytes = downloads.availableBytes(),
            probingQuality = pending.probing && probed.any { (episode, probe) ->
                probe.hasPending(episodeAssignedLanguage(episode, pending, main))
            },
        )
    }

    /**
     * Approximate total of the episodes still to download at each of [options]. An option is left out
     * as soon as one episode's size is unknown: a partial sum would look like the whole.
     */
    private fun totalEstimates(
        pending: PendingDownload,
        options: List<DownloadQuality>,
        main: String?,
    ): Map<DownloadQuality, Long> {
        val missing = pending.episodes.filter { episode -> uiState.value.downloadFor(episode.id)?.isFailed != false }
        if (missing.isEmpty()) return emptyMap()
        return options.mapNotNull { quality ->
            val sizes = missing.map { episode ->
                pending.probes[episode.id]?.estimatedBytes(quality, episodeAssignedLanguage(episode, pending, main))
            }
            if (sizes.any { it == null }) null else quality to sizes.filterNotNull().sum()
        }.toMap()
    }

    private fun clearProbe() {
        probeJob?.cancel()
        probeJob = null
        pendingDownload = null
        pendingConfirmQuality = null
    }

    private fun enqueueEpisodes(
        episodes: List<Episode>,
        quality: DownloadQuality,
        clearSelection: Boolean,
        probes: Map<String, DownloadProbe> = emptyMap(),
        languages: Map<String, String?> = emptyMap(),
        language: String? = null,
    ) {
        val media = load.value.media.dataOrNull ?: return
        val season = load.value.selectedSeasonId?.let { id -> currentSeasons().firstOrNull { it.id == id } } ?: return
        selection.update {
            it.copy(
                mode = if (clearSelection) false else it.mode,
                selected = if (clearSelection) emptySet() else it.selected,
                message = null,
            )
        }
        val scope = workScope ?: viewModelScope
        val mark = downloads.removalMark(media.id)
        scope.launch {
            var queued = 0
            var already = 0
            var failed = 0
            var failure: String? = null
            for (episode in episodes) {
                // "Cancel" or "Delete all" on the title ends the batch.
                if (downloads.removalMark(media.id) != mark) return@launch
                // Reuse the resolved probe of this episode when it was probed; otherwise resolve on enqueue.
                val episodeProbe = probes[episode.id]?.takeIf { it.episodeId == episode.id && !it.isEmpty }
                val episodeLanguage = if (languages.containsKey(episode.id)) languages[episode.id] else language
                val result = attempt {
                    downloads.enqueue(media, season, episode, quality, providerManager, episodeProbe, episodeLanguage, mark)
                }.getOrNull()
                when (result) {
                    is EnqueueResult.Queued -> queued++
                    is EnqueueResult.AlreadyPresent -> already++
                    is EnqueueResult.Failed -> {
                        failed++
                        if (failure == null) failure = result.message
                    }
                    null -> {
                        failed++
                        if (failure == null) failure = GENERIC_ERROR_MESSAGE
                    }
                    EnqueueResult.Cancelled -> return@launch
                }
            }
            val partly = if (queued > 0 && failed > 0) {
                AppStrings.get(Texts.download_partly_failed, queued, failed, failure.orEmpty())
            } else {
                null
            }
            if (queued > 0) {
                val notice = partly ?: if (queued > 1) {
                    AppStrings.get(Texts.download_started_many, queued)
                } else {
                    AppStrings.get(Texts.download_started)
                }
                notices?.show(notice)
            }
            val message = when {
                partly != null -> partly
                queued > 0 -> AppStrings.get(Texts.download_queued)
                failure != null -> failure
                already > 0 -> AppStrings.get(Texts.download_already_present)
                else -> null
            }
            selection.update { it.copy(message = message) }
        }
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
        val MISSING_MESSAGE: String get() = AppStrings.get(Texts.title_missing)
        val SEASONS_ERROR_MESSAGE: String get() = AppStrings.get(Texts.seasons_error)
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val MAX_CONCURRENT_EPISODE_PROBES = 3
        private const val SEASON_PROBE_TOTAL_MILLIS = 20_000L

        /** First regular season (number > 0), specials only when nothing else exists. */
        fun defaultSeason(seasons: List<Season>): Season = seasons.firstOrNull { it.number > 0 } ?: seasons.first()
    }
}
