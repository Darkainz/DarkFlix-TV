package com.darkflix.tv.download

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.SkipTime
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
data class DownloadQuality(val height: Int?, val unknown: Boolean = false) {
    val label: String
        get() = when {
            height != null -> "${height}p"
            unknown -> AppStrings.get(Texts.download_quality_unknown)
            else -> AppStrings.get(Texts.download_quality_best)
        }

    companion object {
        val BEST = DownloadQuality(null)
        val UNKNOWN = DownloadQuality(null, unknown = true)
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
    /** The manifest advertised at least one video variant whose height is unknown. */
    val hasUnknownHeights: Boolean = false,
    /** Bits per second of each height, as far as the manifest advertises them. */
    val bitrates: Map<Int, Long> = emptyMap(),
) {
    /** Every height of this candidate (manifest heights first, then a non-empty initial height), highest first. */
    val availableHeights: List<Int>
        get() = (if (heights.isNotEmpty()) heights else listOf(height))
            .filter { it > 0 }
            .distinct()
            .sortedDescending()

    val qualityLabel: String? get() = availableHeights.firstOrNull()?.let { "${it}p" }
        ?: source.qualityLabel?.trim()?.takeIf { it.isNotEmpty() }

    val hasUnknownResolution: Boolean get() = availableHeights.isEmpty() || hasUnknownHeights

    /** Canonical language tag offered by the source ("VOSTFR", "VF", "VO", "MULTI"...), null when unknown. */
    val language: String? get() = SourceMetadataParser.canonicalLanguageTag(source.language)
}

private const val UNKNOWN_LANGUAGE_KEY = "__unknown_language__"

fun unknownLanguageLabel(): String = AppStrings.get(Texts.download_language_unknown)

/** Canonical, alias-insensitive identity of a language choice (VFF/VFQ/VF share the VF key). */
internal fun languageKey(language: String): String {
    if (language.trim().equals(unknownLanguageLabel(), ignoreCase = true)) return UNKNOWN_LANGUAGE_KEY
    return SourceMetadataParser.canonicalLanguageTag(language)?.lowercase(Locale.ROOT)
        ?: language.trim().lowercase(Locale.ROOT)
}

/** Display order of language tracks: VOSTFR, French dubs, original version, multi, then the rest, unknown last. */
private fun languageRank(language: String): Int = when (languageKey(language)) {
    "vostfr" -> 0
    "vf" -> 1
    "vo" -> 2
    "multi" -> 3
    UNKNOWN_LANGUAGE_KEY -> 5
    else -> 4
}

/** Distinct canonical languages in display order. */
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
    /** Length of the film or episode, null when the providers do not say. */
    val durationSeconds: Int? = null,
    /**
     * Languages with a source that was not read to its end when time ran out: they are offered, not
     * reported absent, and queuing one asks the providers again.
     */
    val uncheckedLanguages: List<String> = emptyList(),
) {
    val key: String get() = DownloadRepository.downloadId(mediaId, seasonId, episodeId)

    val isEmpty: Boolean get() = candidates.isEmpty() && uncheckedLanguages.isEmpty()

    /**
     * Every language tag available among the candidates. When tags exist alongside untagged sources,
     * an explicit "Inconnue" choice exposes the untagged ones too; when every source is untagged the
     * list is empty so the dialog can go straight to resolutions.
     */
    val languages: List<String>
        get() = if (uncheckedLanguages.isNotEmpty() || candidates.any { it.language != null }) {
            orderLanguages(candidates.map { it.language ?: unknownLanguageLabel() } + uncheckedLanguages)
        } else {
            emptyList()
        }

    /** The probe once nothing more will be read: a language only pending so far becomes unchecked. */
    fun settled(): DownloadProbe {
        val (pending, ready) = candidates.partition { it.pending }
        val checked = ready.mapNotNull { it.language }.map(::languageKey).toSet()
        val unchecked = (uncheckedLanguages + pending.mapNotNull { it.language })
            .filterNot { languageKey(it) in checked }
        return copy(candidates = ready, uncheckedLanguages = orderLanguages(unchecked))
    }

    /** True while at least one source is still waiting for its resolution probe. */
    val hasPending: Boolean get() = hasPending(null)

    /** True while a candidate of [language] (every candidate when null) is still being probed. */
    fun hasPending(language: String?): Boolean = candidatesFor(language).any { it.pending }

    /** Candidates offering [language]; every candidate when [language] is null. */
    fun candidatesFor(language: String?): List<DownloadCandidate> {
        if (language == null) return candidates
        val key = languageKey(language)
        return candidates.filter { candidate ->
            (candidate.language?.let(::languageKey) ?: UNKNOWN_LANGUAGE_KEY) == key
        }
    }

    /** Choices offered for every language: best first, then every real height found (descending). */
    val options: List<DownloadQuality> get() = optionsFor(null)

    /**
     * Choices offered for [language]: [DownloadQuality.BEST], every height advertised by candidates of
     * that language, and an explicit [DownloadQuality.UNKNOWN] when some candidates lack a known height.
     */
    fun optionsFor(language: String?): List<DownloadQuality> {
        val pool = candidatesFor(language).filter { !it.pending }
        if (pool.isEmpty()) {
            // Its resolutions are not known yet: the best one can still be asked for.
            val unchecked = language != null && uncheckedLanguages.any { languageKey(it) == languageKey(language) }
            return if (unchecked) listOf(DownloadQuality.BEST) else emptyList()
        }
        val heights = pool.flatMap { it.availableHeights }.distinct().sortedDescending()
        val unknown = if (pool.any { it.hasUnknownResolution }) listOf(DownloadQuality.UNKNOWN) else emptyList()
        return if (heights.isEmpty()) listOf(DownloadQuality.UNKNOWN)
        else listOf(DownloadQuality.BEST) + heights.map { DownloadQuality(it) } + unknown
    }

    /**
     * Approximate size of a download at [quality] in [language]: bitrate x duration. Null when either
     * is unknown.
     */
    fun estimatedBytes(quality: DownloadQuality, language: String? = null): Long? {
        val seconds = durationSeconds?.takeIf { it > 0 } ?: return null
        val candidate = select(quality, language) ?: return null
        val bitrate = candidate.bitrates[candidate.height]?.takeIf { it > 0 } ?: return null
        return bitrate / 8 * seconds
    }

    /** [estimatedBytes] of each of the [options] that has one. */
    fun estimates(options: List<DownloadQuality>, language: String?): Map<DownloadQuality, Long> =
        options.mapNotNull { quality -> estimatedBytes(quality, language)?.let { quality to it } }.toMap()

    /**
     * Resolves the user's manual (quality, language) choice to a candidate. Every source/mirror of
     * the chosen pool stays in [DownloadProbe.candidates] for retry fallback.
     */
    fun select(quality: DownloadQuality, language: String? = null): DownloadCandidate? {
        val pool = candidatesFor(language).filter { !it.pending }
        if (pool.isEmpty()) return null
        if (quality.unknown) {
            val unknown = pool.firstOrNull { it.availableHeights.isEmpty() }
                ?: pool.firstOrNull { it.hasUnknownHeights }
                ?: return null
            return unknown.copy(height = 0, heights = emptyList(), hasUnknownHeights = false)
        }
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
    /** Approximate size of each option (every picked episode together); absent when unknown. */
    val estimates: Map<DownloadQuality, Long> = emptyMap(),
    /** Room left for downloads, set when several episodes are asked for. */
    val freeBytes: Long? = null,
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
                estimates = probe.estimates(probe.optionsFor(null), null),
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
            estimates = selected?.let { probe.estimates(probe.optionsFor(it), it) }.orEmpty(),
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
        downloaded = source.toStreamSource(),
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
    /** External subtitle files kept with the stream. */
    val subtitles: List<String> = emptyList(),
    /** Version the user chose (VF, VOSTFR...), used to keep only its track of an HLS master playlist. */
    val language: String? = null,
)

/** Platform side that fetches the bytes: Media3 on Android, a no-op on platforms without downloads. */
interface DownloadEngine {
    fun enqueue(task: DownloadTask)
    fun remove(id: String) {}
    fun pause(id: String) {}
    fun resume(id: String) {}

    /** Drops a planned automatic retry when the user retries the download first. */
    fun cancelScheduledRetry(id: String) {}

    /** Deletes the bytes fetched for [id] before it is queued again from another link: they are keyed by it. */
    fun discardContent(id: String) {}

    /** Room left where downloads are stored. */
    fun availableBytes(): Long = Long.MAX_VALUE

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

    /** The title was removed while this piece was being prepared: nothing was queued. */
    data object Cancelled : EnqueueResult
}

/** Chooses which source to download for a requested quality. */
object DownloadPlanner {
    /** Kinds the native player reads back from the cache; web embeds only play in a browser. */
    val nativeKinds: Set<StreamKind> = setOf(StreamKind.HLS, StreamKind.DASH, StreamKind.PROGRESSIVE)

    /** Playable sources that can be stored and played offline. */
    fun candidates(sources: List<StreamSource>): List<StreamSource> = sources.filter {
        it.isReadyToPlay && it.kind in nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind)
    }

    /**
     * The best candidate for [quality]: an exact height when one exists, else the highest below the
     * target, else the lowest above it. [DownloadQuality.BEST] takes the highest known quality.
     */
    fun select(sources: List<StreamSource>, quality: DownloadQuality): StreamSource? {
        if (quality.unknown) {
            return candidates(sources).firstOrNull { SourceMetadataParser.qualityInfo(it.qualityLabel).height == null }
        }
        val ranked = candidates(sources)
            .map { it to (SourceMetadataParser.qualityInfo(it.qualityLabel).height ?: 0) }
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
        val height = SourceMetadataParser.qualityInfo(source.qualityLabel).height
        if (height != null) return "${height}p"
        return source.qualityLabel?.trim()?.takeIf { it.isNotEmpty() } ?: requested.label
    }
}
