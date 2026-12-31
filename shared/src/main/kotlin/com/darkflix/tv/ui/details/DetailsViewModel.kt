package com.darkflix.tv.ui.details

import com.darkflix.tv.core.AppStrings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.NoticeCenter
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadProbe
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadQualityUiState
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.EnqueueResult
import com.darkflix.tv.download.languageKey
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.PlayAction
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.dataOrNull
import com.darkflix.tv.ui.components.isPlayableDirectly
import com.darkflix.tv.ui.components.resolvePlayAction
import kotlinx.coroutines.CoroutineScope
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
    /** Offline copy of a film, when one was queued, is downloading or is kept on the device. */
    val download: DownloadItem? = null,
    /** Latest answer to "Télécharger" (queued, already present or why it failed). */
    val downloadMessage: String? = null,
    /** "Choose quality" dialog: probing the providers, then the resolutions they really offer. */
    val downloadDialog: DownloadQualityUiState? = null,
) {
    /** "Lecture" / "Reprendre S1 E3" and where it leads, once the title is known. */
    val playAction: PlayAction? get() = media.dataOrNull?.let { resolvePlayAction(it, progress) }
}

private data class LoadState(
    val media: UiState<Media> = UiState.Loading,
    val refreshing: Boolean = false,
    val metadataNote: String? = null,
)

private data class DownloadRows(
    val rows: List<DownloadItem>,
    val message: String?,
    val dialog: DownloadQualityUiState?,
)

/**
 * Loads a title by id from the library (it was registered before navigating here), marks it as
 * viewed, then asks the providers for full details and remembers the richer result.
 */
class DetailsViewModel(
    private val mediaId: String,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    private val downloads: DownloadRepository = DownloadRepository.unavailable(),
    private val notices: NoticeCenter? = null,
    /** Last language explicitly chosen by the user, preselected in the download dialog. */
    private val downloadLanguage: DownloadLanguagePreference = DownloadLanguagePreference(),
    /** Outlives the screen: queuing may ask the providers again, which takes a while. */
    private val workScope: CoroutineScope? = null,
) : ViewModel() {

    private val load = MutableStateFlow(LoadState())
    private val downloadMessage = MutableStateFlow<String?>(null)
    private val downloadDialog = MutableStateFlow<DownloadQualityUiState?>(null)
    private val providerNames = providerManager.allProviders.associate { it.id to it.displayName }
    private var job: Job? = null
    private var probeJob: Job? = null
    private var pendingProbe: DownloadProbe? = null

    val uiState: StateFlow<DetailsUiState> = combine(
        load,
        library.isFavorite(mediaId).catch { emit(false) },
        library.progressForMedia(mediaId).catch { emit(emptyList()) },
        combine(
            downloads.downloadsForMedia(mediaId).catch { emit(emptyList()) },
            downloadMessage,
            downloadDialog,
        ) { rows, message, dialog -> DownloadRows(rows, message, dialog) },
    ) { state, favorite, progress, download ->
        val media = state.media.dataOrNull
        DetailsUiState(
            media = state.media,
            refreshing = state.refreshing,
            metadataNote = state.metadataNote,
            isFavorite = favorite,
            progress = progress,
            sourceNames = media?.sources.orEmpty().mapNotNull { providerNames[it.providerId] }.distinct(),
            download = download.rows.firstOrNull { it.episodeId == null },
            downloadMessage = download.message,
            downloadDialog = download.dialog,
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

    /**
     * Opens the quality dialog of a film and probes every streaming provider first: the menu only
     * lists the resolutions that can really be downloaded, highest first.
     */
    fun prepareDownload() {
        val media = load.value.media.dataOrNull ?: return
        if (!media.isPlayableDirectly) return
        probeJob?.cancel()
        pendingProbe = null
        downloadMessage.value = null
        downloadDialog.value = DownloadQualityUiState(preparing = true)
        probeJob = viewModelScope.launch {
            fun apply(probe: DownloadProbe) {
                val dialog = downloadDialog.value ?: return
                pendingProbe = probe
                downloadDialog.value = if (dialog.preparing) {
                    DownloadQualityUiState.fromProbe(probe, downloadLanguage.language)
                } else {
                    dialog.merged(probe, downloadLanguage.language)
                }
            }
            val probe = attempt {
                downloads.probe(media, null, null, providerManager) { partial -> apply(partial) }
            }.getOrNull()
            if (downloadDialog.value == null) return@launch
            if (probe == null || probe.isEmpty) {
                pendingProbe = null
                downloadDialog.value = null
                downloadMessage.value = AppStrings.get(Texts.download_no_source)
            } else {
                apply(probe)
            }
        }
    }

    /** Picks the language track in the open download dialog and lists its real resolutions. */
    fun selectDownloadLanguage(language: String) {
        val probe = pendingProbe ?: return
        val dialog = downloadDialog.value ?: return
        if (dialog.preparing) return
        val actual = probe.languages.firstOrNull { languageKey(it) == languageKey(language) } ?: return
        downloadDialog.value = dialog.copy(
            selectedLanguage = actual,
            options = probe.optionsFor(actual),
            estimates = probe.estimates(probe.optionsFor(actual), actual),
            probingQuality = probe.hasPending(actual),
        )
    }

    /** Closes the quality dialog and forgets the probe it was using. */
    fun dismissDownloadDialog() {
        probeJob?.cancel()
        probeJob = null
        pendingProbe = null
        downloadDialog.value = null
    }

    /**
     * Queues the film at the [quality] picked in the dialog, reusing the probe it was built from and
     * the language explicitly selected there. Does nothing while a language still has to be chosen.
     */
    fun confirmDownload(quality: DownloadQuality) {
        val media = load.value.media.dataOrNull ?: return
        if (!media.isPlayableDirectly) return
        val probe = pendingProbe ?: return
        val dialog = downloadDialog.value ?: return
        val language = when {
            probe.languages.isEmpty() -> null
            else -> dialog.selectedLanguage?.takeIf { selected ->
                probe.languages.any { languageKey(it) == languageKey(selected) }
            } ?: return
        }
        if (language != null) downloadLanguage.remember(language)
        dismissDownloadDialog()
        enqueueFilm(media, quality, probe, language)
    }

    /** Queues an offline copy of a film at [quality] without a prior probe; series go through episodes. */
    fun download(quality: DownloadQuality, language: String? = null) {
        val media = load.value.media.dataOrNull ?: return
        if (!media.isPlayableDirectly) return
        enqueueFilm(media, quality, probe = null, language = language)
    }

    private fun enqueueFilm(media: Media, quality: DownloadQuality, probe: DownloadProbe?, language: String?) {
        downloadMessage.value = null
        (workScope ?: viewModelScope).launch {
            val result = attempt {
                downloads.enqueue(media, null, null, quality, providerManager, probe, language)
            }.getOrNull()
            if (result is EnqueueResult.Queued) notices?.show(AppStrings.get(Texts.download_started))
            downloadMessage.value = when (result) {
                is EnqueueResult.Queued -> AppStrings.get(Texts.download_queued)
                is EnqueueResult.AlreadyPresent -> AppStrings.get(Texts.download_already_present)
                is EnqueueResult.Failed -> result.message
                EnqueueResult.Cancelled -> null
                null -> GENERIC_ERROR_MESSAGE
            }
        }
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
