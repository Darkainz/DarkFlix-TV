package com.darkflix.tv.download

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.SkipTime
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import kotlinx.serialization.Serializable
import java.util.Locale

/** Lifecycle of one offline download, mirrored from the platform engine. */
enum class DownloadStatus { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED }

/**
 * Resolution the user asks for: [height] is a pixel height (1080, 720...) or null for the best
 * resolution the sources offer. The planner takes the closest source available when it is missing.
 */
data class DownloadQuality(val height: Int?) {
    val label: String get() = height?.let { "${it}p" } ?: AppStrings.get(Texts.download_quality_best)

    companion object {
        val BEST = DownloadQuality(null)
        val P1080 = DownloadQuality(1080)
        val P720 = DownloadQuality(720)
        val P480 = DownloadQuality(480)
        val P360 = DownloadQuality(360)

        /** Fallback preset list, used where no real probe was made. */
        val presets: List<DownloadQuality> = listOf(BEST, P1080, P720, P480, P360)
    }
}

/**
 * One resolved stream that can be downloaded, with every video height it really offers when known.
 * [height] is the best height of the candidate (used to rank candidates); [heights] keeps every
 * resolution advertised by its manifest so the dialog can offer each of them.
 */
data class DownloadCandidate(
    val source: DownloadSource,
    val height: Int = 0,
    val heights: List<Int> = emptyList(),
    /** True while the source was found but its web embed / manifest has not been probed yet. */
    val pending: Boolean = false,
) {
    /** Every real height of this candidate, highest first. */
    val availableHeights: List<Int>
        get() = (if (heights.isNotEmpty()) heights else listOf(height))
            .filter { it > 0 }
            .distinct()
            .sortedDescending()

    val qualityLabel: String? get() = availableHeights.firstOrNull()?.let { "${it}p" }

    /** Language track offered by the source ("VOSTFR", "VF"...), null when the provider gave none. */
    val language: String? get() = source.language?.trim()?.takeIf { it.isNotEmpty() }
}

/** Case-insensitive identity of a language label. */
internal fun languageKey(language: String): String = language.trim().lowercase(Locale.ROOT)

/** Display order of language tracks: VOSTFR, French dubs, original version, multi, then the rest. */
private fun languageRank(language: String): Int = when (languageKey(language)) {
    "vostfr", "vostfr.", "stfr" -> 0
    "vf", "vff", "vfq", "truefrench", "french" -> 1
    "vo", "vost", "original", "original version" -> 2
    "multi" -> 3
    else -> 4
}

/** Distinct languages in display order (VOSTFR, VF, VO, multi, then the rest). */
fun orderLanguages(languages: Collection<String>): List<String> =
    languages.map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinctBy(::languageKey)
        .sortedWith(compareBy<String> { languageRank(it) }.thenBy { languageKey(it) })

/**
 * Result of asking every enabled provider which downloadable streams exist for one title or episode
 * ([DownloadRepository.probe]). It already holds the resolved streams, so confirming a quality queues
 * the download without asking the providers again.
 */
data class DownloadProbe(
    val mediaId: String,
    val seasonId: String?,
    val episodeId: String?,
    /** Best first: highest known height first, unknown heights last, provider order for ties. */
    val candidates: List<DownloadCandidate>,
) {
    val key: String get() = DownloadRepository.downloadId(mediaId, seasonId, episodeId)

    val isEmpty: Boolean get() = candidates.isEmpty()

    /** Every language track available among the candidates, in display order. */
    val languages: List<String> get() = orderLanguages(candidates.mapNotNull { it.language })

    /** True while at least one source is still waiting for its resolution probe. */
    val hasPending: Boolean get() = hasPending(null)

    /** True while a candidate of [language] (every candidate when null) is still being probed. */
    fun hasPending(language: String?): Boolean = candidatesFor(language).any { it.pending }

    /** Candidates offering [language]; every candidate when [language] is null. */
    fun candidatesFor(language: String?): List<DownloadCandidate> {
        if (language == null) return candidates
        val key = languageKey(language)
        return candidates.filter { candidate -> candidate.language?.let(::languageKey) == key }
    }

    /** Choices offered for every language: best first, then every real height found (descending). */
    val options: List<DownloadQuality> get() = optionsFor(null)

    /**
     * Choices offered for [language]: [DownloadQuality.BEST] then every real height advertised by
     * the candidates of that language, highest first. Empty when no candidate offers it.
     */
    fun optionsFor(language: String?): List<DownloadQuality> {
        // Sources still being probed cannot be chosen yet: wait until their real heights are known.
        val pool = candidatesFor(language).filter { !it.pending }
        if (pool.isEmpty()) return emptyList()
        val heights = pool.flatMap { it.availableHeights }.distinct().sortedDescending()
        return listOf(DownloadQuality.BEST) + heights.map { DownloadQuality(it) }
    }

    /**
     * Same rule as [DownloadPlanner.select] inside the candidates of [language]: BEST takes the
     * highest available height, else exact height, else closest below, else smallest above.
     */
    fun select(quality: DownloadQuality, language: String? = null): DownloadCandidate? {
        val pool = candidatesFor(language).filter { !it.pending }
        if (pool.isEmpty()) return null
        val best = pool.first()
        val target = quality.height ?: return best.copy(heights = best.availableHeights)
        val heights = pool.flatMap { it.availableHeights }.distinct()
        val chosen = when {
            target in heights -> target
            else -> heights.filter { it in 1 until target }.maxOrNull()
                ?: heights.filter { it > target }.minOrNull()
        } ?: return best.copy(heights = best.availableHeights)
        val candidate = pool.firstOrNull { chosen in it.availableHeights }
            ?: pool.firstOrNull { it.height == chosen }
            ?: best
        return candidate.copy(height = chosen, heights = listOf(chosen))
    }
}

/**
 * Progress of the "choose language and quality" dialog. [languages] lists the real tracks found;
 * [selectedLanguage] is null until the user explicitly picks one (or a saved preference matched).
 * [options] only holds resolutions of [selectedLanguage] once it is chosen (or of every source when
 * the providers gave no language at all). [probingQuality] stays true while resolutions of the
 * selected language are still being read, so the language can already be shown before qualities.
 * For a multi-episode download, [missingLanguageEpisodes] lists the episodes that do not offer
 * [selectedLanguage]; [missingLanguageOptions] holds the languages they can be downloaded in.
 */
data class DownloadQualityUiState(
    val preparing: Boolean = false,
    val probingQuality: Boolean = false,
    val languages: List<String> = emptyList(),
    val selectedLanguage: String? = null,
    val options: List<DownloadQuality> = emptyList(),
    val missingLanguageEpisodes: List<Int> = emptyList(),
    val missingLanguageOptions: List<String> = emptyList(),
) {
    /** True while the user still has to pick a language before seeing resolutions. */
    val needsLanguage: Boolean get() = languages.isNotEmpty() && selectedLanguage == null

    /** True while the dialog asks the language of episodes that lack the chosen one. */
    val askingMissingLanguage: Boolean
        get() = missingLanguageEpisodes.isNotEmpty() && missingLanguageOptions.isNotEmpty()

    /**
     * Applies a fresher probe snapshot while keeping the language the user explicitly picked (or
     * the saved preference when nothing was picked yet). Used while a probe streams partial results.
     */
    fun merged(probe: DownloadProbe, preferredLanguage: String?): DownloadQualityUiState {
        val found = probe.languages
        if (found.isEmpty()) {
            return copy(
                preparing = false,
                languages = emptyList(),
                selectedLanguage = null,
                options = probe.optionsFor(null),
                probingQuality = probe.hasPending(null),
                missingLanguageEpisodes = emptyList(),
                missingLanguageOptions = emptyList(),
            )
        }
        val selected = selectedLanguage?.let { current -> found.firstOrNull { languageKey(it) == languageKey(current) } }
            ?: preferredLanguage?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { preferred -> found.firstOrNull { languageKey(it) == languageKey(preferred) } }
        return copy(
            preparing = false,
            languages = found,
            selectedLanguage = selected,
            options = selected?.let(probe::optionsFor).orEmpty(),
            probingQuality = selected != null && probe.hasPending(selected),
            missingLanguageEpisodes = emptyList(),
            missingLanguageOptions = emptyList(),
        )
    }

    companion object {
        /** Builds the dialog state from a probe and the last saved language preference. */
        fun fromProbe(probe: DownloadProbe, preferredLanguage: String?): DownloadQualityUiState =
            DownloadQualityUiState(preparing = true).merged(probe, preferredLanguage)
    }
}

@Serializable
data class DownloadSubtitle(val url: String, val language: String, val label: String, val mimeType: String = "text/vtt")

/**
 * Everything needed to play a downloaded stream without any provider: the final resolved URL, the
 * headers it requires and the stream kind. Kept in the download row so a restart needs no network.
 */
@Serializable
data class DownloadSource(
    val providerId: String,
    val id: String,
    val label: String,
    val url: String,
    val kind: StreamKind,
    val qualityLabel: String? = null,
    val language: String? = null,
    val subtitles: List<DownloadSubtitle> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
) {
    fun toStreamSource(): StreamSource = StreamSource(
        providerId = providerId,
        id = id,
        label = label,
        url = url,
        kind = kind,
        qualityLabel = qualityLabel,
        language = language,
        subtitles = subtitles.map { SubtitleTrack(it.url, it.language, it.label, it.mimeType) },
        headers = headers,
        resolverKey = null,
        unresolved = null,
    )
}

/** Snapshot of one downloadable title, season and episode, with the stream that was chosen. */
@Serializable
data class DownloadPayload(
    val media: Media,
    val season: Season? = null,
    val episode: Episode? = null,
    val source: DownloadSource,
    /** Intro/outro intervals (AniSkip) saved with an offline anime episode, if any were found. */
    val skipTimes: List<SkipTime> = emptyList(),
) {
    fun toPlaybackRequest(startPositionMs: Long = 0L): PlaybackRequest = PlaybackRequest(
        media = media,
        season = season,
        episode = episode,
        source = source.toStreamSource(),
        alternatives = emptyList(),
        startPositionMs = startPositionMs,
        auto = false,
        skipTimes = skipTimes,
        offline = true,
    )
}

/** One download handed to the platform engine. */
data class DownloadTask(
    val id: String,
    val url: String,
    val kind: StreamKind,
    val headers: Map<String, String> = emptyMap(),
    /** Real height chosen for the download, used to keep only that variant of an HLS master playlist. */
    val height: Int? = null,
)

/** Platform side that fetches the bytes: Media3 on Android, a no-op on platforms without downloads. */
interface DownloadEngine {
    fun enqueue(task: DownloadTask)
    fun remove(id: String) {}
    fun pause(id: String) {}
    fun resume(id: String) {}

    /** Drops a planned automatic retry when the user retries the download first. */
    fun cancelScheduledRetry(id: String) {}

    object None : DownloadEngine {
        override fun enqueue(task: DownloadTask) = Unit
    }
}

/** One row of the downloads tab. */
data class DownloadItem(
    val id: String,
    val mediaId: String,
    val seasonId: String?,
    val episodeId: String?,
    val seasonNumber: Int?,
    val episodeNumber: Int?,
    val title: String,
    val episodeTitle: String?,
    val posterUrl: String?,
    val qualityLabel: String?,
    val status: DownloadStatus,
    val bytesDownloaded: Long,
    /** -1 while the engine does not know the total size. */
    val totalBytes: Long,
    /** Progress reported by the engine (0-100), which also covers HLS streams of unknown total size. */
    val percentDownloaded: Int = 0,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long,
    /** Kind of the downloaded title (anime, series, film...), from its snapshot; null when unreadable. */
    val mediaType: MediaType? = null,
    /** Hero image of the downloaded title, from its snapshot; null when unreadable. */
    val backdropUrl: String? = null,
    /** Language track of the stored stream ("VOSTFR", "VF"...), from its snapshot; null when unknown. */
    val language: String? = null,
) {
    val fraction: Float
        get() = when {
            totalBytes > 0 -> (bytesDownloaded.toFloat() / totalBytes).coerceIn(0f, 1f)
            percentDownloaded > 0 -> (percentDownloaded / 100f).coerceIn(0f, 1f)
            else -> 0f
        }

    /**
     * Progress shown on thumbnails and cards: 100 once kept offline, the engine percentage when it
     * knows one (HLS has no total size), else the floor of the bytes ratio.
     */
    val percent: Int
        get() = when {
            status == DownloadStatus.COMPLETED -> 100
            percentDownloaded > 0 -> percentDownloaded.coerceIn(0, 99)
            totalBytes > 0 -> ((bytesDownloaded.coerceAtLeast(0L) * 100L) / totalBytes).toInt().coerceIn(0, 100)
            else -> 0
        }
    val isCompleted: Boolean get() = status == DownloadStatus.COMPLETED
    val isFailed: Boolean get() = status == DownloadStatus.FAILED
    val isActive: Boolean
        get() = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING || status == DownloadStatus.PAUSED
}

sealed interface EnqueueResult {
    data class Queued(val id: String) : EnqueueResult
    data class AlreadyPresent(val status: DownloadStatus) : EnqueueResult
    data class Failed(val message: String) : EnqueueResult
}

/** Chooses which source to download for a requested quality. */
object DownloadPlanner {
    /** Kinds the native player reads back from the cache; web embeds only play in a browser. */
    val nativeKinds: Set<StreamKind> = setOf(StreamKind.HLS, StreamKind.DASH, StreamKind.PROGRESSIVE)

    /** Playable sources that can be stored and played offline. */
    fun candidates(sources: List<StreamSource>): List<StreamSource> = sources.filter {
        it.isPlayable && it.kind in nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind)
    }

    /**
     * The best candidate for [quality]: an exact height when one exists, else the highest below the
     * target, else the lowest above it. [DownloadQuality.BEST] takes the highest known quality.
     */
    fun select(sources: List<StreamSource>, quality: DownloadQuality): StreamSource? {
        val ranked = candidates(sources)
            .map { it to SourceRanking.qualityHeight(it.qualityLabel) }
            .withIndex()
            .sortedWith(
                compareBy<IndexedValue<Pair<StreamSource, Int>>> { if (it.value.second > 0) 0 else 1 }
                    .thenByDescending { it.value.second }
                    .thenBy { it.index },
            )
            .map { it.value }
        if (ranked.isEmpty()) return null
        val target = quality.height ?: return ranked.first().first
        return ranked.firstOrNull { it.second == target }?.first
            ?: ranked.filter { it.second in 1 until target }.maxByOrNull { it.second }?.first
            ?: ranked.filter { it.second > target }.minByOrNull { it.second }?.first
            ?: ranked.first().first
    }

    /** What the downloads tab shows for the source that was kept: its real height when known. */
    fun qualityLabel(source: StreamSource, requested: DownloadQuality): String {
        val height = SourceRanking.qualityHeight(source.qualityLabel)
        if (height > 0) return "${height}p"
        return source.qualityLabel?.takeIf { it.isNotBlank() } ?: requested.label
    }
}
