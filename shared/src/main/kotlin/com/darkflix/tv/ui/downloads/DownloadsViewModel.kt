package com.darkflix.tv.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.ui.components.GENERIC_ERROR_MESSAGE
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.components.toUiState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * One downloaded title (an anime, a series or a film) and every download kept for it, grouped under
 * a single banner in the Downloads tab. [items] are ordered by season then episode (films: by date).
 */
data class DownloadTitle(
    val mediaId: String,
    val title: String,
    val type: MediaType?,
    val backdropUrl: String?,
    val posterUrl: String?,
    val items: List<DownloadItem>,
) {
    /** True for an episode download (series, anime, cartoon with episodes); false for a film. */
    val isSeries: Boolean get() = items.any { it.episodeId != null }

    /** Banner artwork, best first: backdrop then poster. */
    val bannerUrls: List<String>
        get() = listOfNotNull(backdropUrl, posterUrl).filter { it.isNotBlank() }.distinct()

    val completedCount: Int get() = items.count { it.isCompleted }

    val allCompleted: Boolean get() = items.isNotEmpty() && items.all { it.isCompleted }

    /** Language tracks shown on the card badges, in first-seen order. */
    val languages: List<String>
        get() = items.mapNotNull { it.language?.trim()?.takeIf(String::isNotEmpty) }.distinct()

    /** Resolutions shown on the card badges, in first-seen order. */
    val qualities: List<String>
        get() = items.mapNotNull { it.qualityLabel?.trim()?.takeIf(String::isNotEmpty) }.distinct()

    /** Most meaningful status of the title: anything still moving comes before a failure or "done". */
    val status: DownloadStatus
        get() = when {
            items.any { it.status == DownloadStatus.DOWNLOADING } -> DownloadStatus.DOWNLOADING
            items.any { it.status == DownloadStatus.QUEUED } -> DownloadStatus.QUEUED
            items.any { it.status == DownloadStatus.PAUSED } -> DownloadStatus.PAUSED
            items.any { it.status == DownloadStatus.FAILED } -> DownloadStatus.FAILED
            else -> DownloadStatus.COMPLETED
        }

    /** Active = queued, downloading or paused: the title still has something to finish or keep. */
    val isActive: Boolean get() = items.any { it.isActive }

    val canPause: Boolean
        get() = items.any { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }

    val canResume: Boolean get() = items.any { it.status == DownloadStatus.PAUSED }

    /** Share of the title kept so far: completed episodes count fully, the others by their own fraction. */
    val fraction: Float
        get() = if (items.isEmpty()) {
            0f
        } else {
            (items.sumOf { if (it.isCompleted) 1.0 else it.fraction.toDouble() } / items.size).toFloat().coerceIn(0f, 1f)
        }

    val percent: Int
        get() = if (allCompleted) 100 else (fraction * 100f).toInt().coerceIn(0, 99)

    val totalBytes: Long
        get() = items.sumOf { item -> if (item.totalBytes > 0) item.totalBytes else item.bytesDownloaded.coerceAtLeast(0L) }
}

/** State of the top-level Downloads tab: the rows, both sections and the measured speed of each active row. */
data class DownloadsUiState(
    val downloads: UiState<List<DownloadItem>> = UiState.Loading,
    /** Bytes per second of each actively downloading row, sampled about once a second. */
    val speeds: Map<String, Long> = emptyMap(),
    /** Every row grouped by title (active and completed items together), used by the title detail. */
    val titles: List<DownloadTitle> = emptyList(),
    /** Top section: titles with rows still queued, downloading, paused or failed. */
    val activeTitles: List<DownloadTitle> = emptyList(),
    /** Bottom section: titles with rows completely kept on the device. */
    val downloadedTitles: List<DownloadTitle> = emptyList(),
    /** Saved watch progress of the downloaded titles, by media id. */
    val progress: Map<String, List<WatchProgress>> = emptyMap(),
    /** Bytes the downloads take on the device. */
    val usedBytes: Long = 0L,
    /** Room left for downloads, null when the platform cannot tell. */
    val freeBytes: Long? = null,
)

/**
 * Top-level "Téléchargements" tab: every kept title with its progress, size, resolution and measured
 * download speed, plus pause / resume / retry / delete / offline play.
 */
class DownloadsViewModel(
    private val downloads: DownloadRepository,
    private val library: LibraryRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sampleIntervalMillis: Long = DEFAULT_SAMPLE_INTERVAL_MILLIS,
) : ViewModel() {

    private val rows = MutableStateFlow<UiState<List<DownloadItem>>>(UiState.Loading)
    private val speeds = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val latest = MutableStateFlow<List<DownloadItem>>(emptyList())
    private val samples = mutableMapOf<String, ByteSample>()
    private var ticker: Job? = null
    private var knownIds: Set<String> = emptySet()
    /** Bumped to read the free space again. */
    private val freeSpaceChecks = MutableStateFlow(0)
    private var freeSpaceJob: Job? = null

    private data class ByteSample(val bytes: Long, val at: Long)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val progress = latest
        .map { items -> items.map { it.mediaId }.toSet() }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyMap<String, List<WatchProgress>>())
            } else {
                combine(
                    ids.map { id ->
                        library.progressForMedia(id).catch { emit(emptyList()) }.map { id to it }
                    },
                ) { it.toMap() }
            }
        }
        // The rows never wait for the watch state.
        .onStart { emit(emptyMap()) }

    val uiState: StateFlow<DownloadsUiState> = combine(rows, speeds, progress, freeSpaceChecks) { state, currentSpeeds, watched, _ ->
        val items = (state as? UiState.Content)?.data.orEmpty()
        DownloadsUiState(
            downloads = state,
            speeds = currentSpeeds,
            titles = groupDownloads(items),
            activeTitles = groupDownloads(items.filter { !it.isCompleted }),
            downloadedTitles = groupDownloads(items.filter { it.isCompleted }),
            progress = watched,
            usedBytes = usedBytes(items),
            freeBytes = downloads.availableBytes(),
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), DownloadsUiState())

    init {
        viewModelScope.launch {
            downloads.downloads
                .map<List<DownloadItem>, UiState<List<DownloadItem>>> { it.toUiState() }
                .onStart { emit(UiState.Loading) }
                .catch { emit(UiState.Error(GENERIC_ERROR_MESSAGE)) }
                .collect { state ->
                    rows.value = state
                    val items = (state as? UiState.Content)?.data.orEmpty()
                    latest.value = items
                    onRowsChanged(items)
                }
        }
    }

    /** Keeps the speed ticker running only while at least one download is really downloading. */
    private fun onRowsChanged(items: List<DownloadItem>) {
        val ids = items.mapTo(mutableSetOf()) { it.id }
        if (!ids.containsAll(knownIds)) recheckFreeSpace()
        knownIds = ids
        val downloadingIds = items.filter { it.status == DownloadStatus.DOWNLOADING }.map { it.id }.toSet()
        samples.keys.retainAll(downloadingIds)
        speeds.value = speeds.value.filterKeys { it in downloadingIds }
        if (downloadingIds.isEmpty()) {
            ticker?.cancel()
            ticker = null
        } else if (ticker?.isActive != true) {
            ticker = viewModelScope.launch {
                while (true) {
                    delay(sampleIntervalMillis)
                    sampleSpeeds()
                }
            }
        }
    }

    /** The engine deletes the bytes after the row is gone, and nothing else may refresh the state. */
    private fun recheckFreeSpace() {
        freeSpaceJob?.cancel()
        freeSpaceJob = viewModelScope.launch {
            for (wait in FREE_SPACE_RECHECK_MILLIS) {
                delay(wait)
                freeSpaceChecks.value++
            }
        }
    }

    private fun sampleSpeeds() {
        val now = clock()
        val downloading = latest.value.filter { it.status == DownloadStatus.DOWNLOADING }
        val updated = mutableMapOf<String, Long>()
        for (item in downloading) {
            val previous = samples[item.id]
            samples[item.id] = ByteSample(item.bytesDownloaded, now)
            if (previous != null && now > previous.at) {
                val delta = item.bytesDownloaded - previous.bytes
                if (delta > 0) updated[item.id] = delta * 1000L / (now - previous.at)
            }
        }
        speeds.value = updated
    }

    /** Builds the offline playback request of [item], resuming where it was left. */
    fun playDownload(item: DownloadItem, onReady: (PlaybackRequest) -> Unit) {
        viewModelScope.launch {
            val request = attempt { downloads.playbackRequestWithResume(item, library) }.getOrNull() ?: return@launch
            onReady(request)
        }
    }

    fun pauseDownload(item: DownloadItem) {
        downloads.pause(item.id)
    }

    fun resumeDownload(item: DownloadItem) {
        downloads.resume(item.id)
    }

    fun retryDownload(item: DownloadItem) {
        viewModelScope.launch { attempt { downloads.retry(item.id) } }
    }

    fun removeDownload(item: DownloadItem) {
        viewModelScope.launch { attempt { downloads.remove(item.id) } }
    }

    /** "Cancel" or "Delete all" on a title. */
    fun removeTitle(title: DownloadTitle) {
        val unfinished = title.items.any { !it.isCompleted }
        viewModelScope.launch {
            attempt { downloads.removeTitle(title.mediaId, title.items.map { it.id }, unfinishedToo = unfinished) }
        }
    }

    /** Pauses every queued or downloading item of [title] from the active section card. */
    fun pauseTitle(title: DownloadTitle) {
        title.items
            .filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
            .forEach { downloads.pause(it.id) }
    }

    /** Resumes every paused item of [title] from the active section card. */
    fun resumeTitle(title: DownloadTitle) {
        title.items.filter { it.status == DownloadStatus.PAUSED }.forEach { downloads.resume(it.id) }
    }

    /** Re-queues every failed item of [title] from the active section card. */
    fun retryTitle(title: DownloadTitle) {
        viewModelScope.launch {
            title.items.filter { it.isFailed }.forEach { item -> attempt { downloads.retry(item.id) } }
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        private const val DEFAULT_SAMPLE_INTERVAL_MILLIS = 1_000L
        private val FREE_SPACE_RECHECK_MILLIS = longArrayOf(1_000L, 4_000L)

        /** Orders the title banners: downloads still moving first, then paused, failed, and done ones. */
        private fun statusOrder(status: DownloadStatus): Int = when (status) {
            DownloadStatus.DOWNLOADING -> 0
            DownloadStatus.QUEUED -> 1
            DownloadStatus.PAUSED -> 2
            DownloadStatus.FAILED -> 3
            DownloadStatus.COMPLETED -> 4
        }

        /**
         * Groups every download row by title; episodes of a title are ordered by season, then episode.
         * Completed titles sort alphabetically; active ones by status (downloading, queued, paused,
         * failed) and then by title.
         */
        fun groupDownloads(rows: List<DownloadItem>): List<DownloadTitle> =
            rows.groupBy { it.mediaId }.map { (mediaId, grouped) ->
                val items = grouped.sortedWith(
                    compareBy<DownloadItem> { it.seasonNumber ?: 0 }
                        .thenBy { it.episodeNumber ?: 0 }
                        .thenBy { it.createdAt },
                )
                DownloadTitle(
                    mediaId = mediaId,
                    title = items.first().title,
                    type = items.firstNotNullOfOrNull { it.mediaType },
                    backdropUrl = items.firstNotNullOfOrNull { it.backdropUrl?.takeIf(String::isNotBlank) },
                    posterUrl = items.firstNotNullOfOrNull { it.posterUrl?.takeIf(String::isNotBlank) },
                    items = items,
                )
            }.sortedWith(
                compareBy<DownloadTitle> { statusOrder(it.status) }.thenBy { it.title.lowercase() },
            )
    }
}
