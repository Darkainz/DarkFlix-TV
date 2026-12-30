package com.darkflix.tv.download

import com.darkflix.tv.core.AppLog
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.local.DownloadDao
import com.darkflix.tv.data.local.DownloadEntity
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.SkipTime
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Offline downloads: the shared source of truth (Room table) and the rules for turning a title,
 * season or episode into a downloadable resolved stream. The platform [DownloadEngine] only moves
 * bytes and reports its progress back through [updateFromEngine] / [onEngineRemoved].
 *
 * Before offering qualities, [probe] asks every enabled streaming provider, resolves the web embeds
 * that can be resolved and reads the real resolution of each HLS/DASH manifest. [enqueue] reuses that
 * probe so confirming the dialog queues the chosen stream without asking the providers again.
 */
class DownloadRepository(
    private val dao: DownloadDao,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val clock: () -> Long = System::currentTimeMillis,
    private val streamProbe: StreamProbe = StreamProbe.None,
    private val skipTimesSource: SkipTimesSource = SkipTimesSource.None,
    /** Maximum collection window for films/series; partial results are emitted as soon as found. */
    private val probeGraceMillis: Long = DEFAULT_PROBE_GRACE_MILLIS,
    /** Hard upper bound for an anime probe (including reader fallbacks). */
    private val animeProbeDeadlineMillis: Long = DEFAULT_ANIME_PROBE_DEADLINE_MILLIS,
    /**
     * Providers used to get a fresh link when a failed download is retried. Null keeps the stored
     * source (tests and platforms without streaming providers).
     */
    private val providerManager: ProviderManager? = null,
    /**
     * Optional WebView bridge turning unresolvable WEB_EMBED pages (Movix, StreamBert, BingeBang...)
     * into verified native HLS/DASH streams without ever listing sources in the download menu.
     */
    private val embedCaptureBridge: EmbedCaptureBridge = EmbedCaptureBridge.None,
) {
    @Volatile
    private var engine: DownloadEngine = DownloadEngine.None

    /** Keeps a removal from landing between the last check of a retry and the row it writes back. */
    private val retryWrites = Mutex()

    private val failures = FailureMemory(clock)

    /** Binds the platform engine once it exists (it is built over this repository). */
    fun attachEngine(engine: DownloadEngine) {
        this.engine = engine
    }

    /** Room left where downloads are stored, null when the platform cannot tell. */
    fun availableBytes(): Long? = engine.availableBytes().takeIf { it != Long.MAX_VALUE }

    /** Every download, newest titles first, episodes of a title in order. */
    val downloads: Flow<List<DownloadItem>> = dao.downloads().map { rows -> rows.map { it.toDomain() } }

    /** Downloads of one title, used to badge episodes and films already kept offline. */
    fun downloadsForMedia(mediaId: String): Flow<List<DownloadItem>> =
        dao.downloadsForMedia(mediaId).map { rows -> rows.map { it.toDomain() } }

    suspend fun item(id: String): DownloadItem? = dao.download(id)?.toDomain()

    /**
     * Finds the downloadable sources of this title/season/episode without waiting forever:
     * results arrive as providers answer ([onProgress] is called with growing snapshots). For an anime,
     * Vidmoly (or one Anime-Sama reader per language) is tried first and remaining readers serve as
     * fallbacks; films and series collect every provider within one hard window. Each source's language
     * is exposed before its resolution is read, then manifest heights and audio languages enrich it.
     * Never throws for a provider failure: an empty probe means nothing can be downloaded.
     */
    suspend fun probe(
        media: Media,
        season: Season?,
        episode: Episode?,
        providerManager: ProviderManager,
        onProgress: (DownloadProbe) -> Unit = {},
    ): DownloadProbe = probeWithOptions(
        media = media,
        season = season,
        episode = episode,
        providerManager = providerManager,
        includeAlternatives = false,
        onProgress = onProgress,
    )

    /**
     * [includeAlternatives] also resolves the sources skipped by the normal anime shortcut (every
     * reader of Anime-Sama, other providers) and waits for all of them: used when retrying a failed
     * download so another reader can replace the one whose host keeps failing.
     */
    private suspend fun probeWithOptions(
        media: Media,
        season: Season?,
        episode: Episode?,
        providerManager: ProviderManager,
        includeAlternatives: Boolean,
        onProgress: (DownloadProbe) -> Unit,
    ): DownloadProbe = coroutineScope {
        val events = Channel<ProbeEvent>(Channel.UNLIMITED)
        val anime = media.type == MediaType.ANIME
        val minutes = if (episode != null) episode.durationMinutes else media.runtimeMinutes
        val durationSeconds = minutes?.takeIf { it > 0 }?.times(60)
        val rawOrder = LinkedHashMap<String, StreamSource>()
        // Anime-Sama's lien.php calls pass a global 3 s spacing limiter: stacking 4-6 concurrent reader
        // resolves makes them expire together, and cancelled calls still push the next limiter slot by 3 s.
        val animeResolvePermits = kotlinx.coroutines.sync.Semaphore(2)
        val embedOrder = LinkedHashMap<String, StreamSource>()
        val candidateOrder = HashMap<String, Int>()
        var nextCandidateOrder = 0
        var launchedEmbedCount = 0
        var embedSettled = false
        val launchedEmbedByGroup = mutableMapOf<String, Int>()
        val chosen = LinkedHashSet<String>()
        val failedKeys = mutableSetOf<String>()
        val candidates = LinkedHashMap<String, DownloadCandidate>()
        val workers = mutableListOf<Job>()
        var pendingWork = 0
        val pendingKeys = mutableSetOf<String>()
        var streamsDone = false
        var animeChosen = false
        var animeEmbedFallbackTried = false
        var deadlineReached = false
        val graceJob: Job = launch {
            delay(if (anime) animeProbeDeadlineMillis else probeGraceMillis)
            events.send(ProbeEvent.GraceElapsed)
        }
        val embedStarterJob: Job? = if (!anime && embedCaptureBridge !== EmbedCaptureBridge.None) {
            launch {
                delay(EMBED_INITIAL_SETTLE_MILLIS)
                events.send(ProbeEvent.EmbedBatchReady)
            }
        } else {
            null
        }

        fun rawKeyOf(source: StreamSource): String =
            "${source.providerId}|${source.id}|${source.language.orEmpty()}|${source.resolverKey ?: source.url}"

        fun embedTaskKeyOf(source: StreamSource): String = "embed|" + rawKeyOf(source)

        fun embedGroupKey(source: StreamSource): String =
            SourceMetadataParser.canonicalLanguageTag(source.language) ?: "__unknown__"

        fun currentProbe(): DownloadProbe {
            val indexed = candidates.mapNotNull { (key, candidate) -> candidateOrder[key]?.let { it to candidate } }
            // Keep every source/mirror variant: the dialog derives its language and height sets from this
            // pool, while retry and selection can fall back to a secondary source at the same quality.
            val sorted = indexed.sortedWith(
                compareBy<Pair<Int, DownloadCandidate>> { if (it.second.height > 0) 0 else 1 }
                    .thenByDescending { it.second.height }
                    .thenBy {
                        if (anime) SourceRanking.animeTier(it.second.source.providerId, it.second.source.label, it.second.source.url) else 0
                    }
                    .thenBy { it.first },
            ).map { it.second }
            return DownloadProbe(
                mediaId = media.id,
                seasonId = season?.id,
                episodeId = episode?.id,
                candidates = sorted,
                durationSeconds = durationSeconds,
            )
        }

        fun emitProgress() {
            val snapshot = currentProbe()
            if (!snapshot.isEmpty) onProgress(snapshot)
        }

        fun toCandidate(usable: StreamSource, inspected: StreamProbeResult?): DownloadCandidate {
            val real = inspected?.let { info ->
                info.heights.filter { it > 0 }
                    .ifEmpty { listOfNotNull(info.height.takeIf { it > 0 }) }
                    .distinct()
                    .sortedDescending()
            }.orEmpty()
            val heights = real.ifEmpty {
                listOfNotNull(SourceMetadataParser.qualityInfo(usable.qualityLabel).height)
            }
            val source = usable.toDownloadSource()
            val dropped = if (SourceMetadataParser.canonicalLanguageTag(source.language) == SourceMetadataParser.VOSTFR) {
                inspected?.frenchAudioBps ?: 0L
            } else {
                0L
            }
            return DownloadCandidate(
                source = source,
                height = heights.firstOrNull() ?: 0,
                heights = heights,
                pending = false,
                hasUnknownHeights = inspected?.hasUnknownHeightVariants == true,
                bitrates = inspected?.bitrates.orEmpty().mapValues { it.value - dropped },
            )
        }

        val streamJob = launch {
            try {
                providerManager.streams(media, season, episode).collect { progress ->
                    events.send(ProbeEvent.Streams(progress.sources, progress.done))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                events.send(ProbeEvent.StreamsFinished)
            }
        }

        fun register(sources: List<StreamSource>) {
            for (source in sources) {
                if (!source.isPlayable || !StreamMedia.isAllowedUrl(source.url, source.kind)) continue
                if (source.kind == StreamKind.WEB_EMBED && source.resolverKey.isNullOrBlank()) {
                    // Captured through a temporary WebView by the platform bridge, never listed as a source.
                    if (embedCaptureBridge !== EmbedCaptureBridge.None) {
                        val embedKey = rawKeyOf(source)
                        if (embedKey !in embedOrder) embedOrder[embedKey] = source
                    }
                    continue
                }
                if (source.kind !in DownloadPlanner.nativeKinds && source.resolverKey.isNullOrBlank()) continue
                val key = rawKeyOf(source)
                if (key !in rawOrder) rawOrder[key] = source
            }
        }

        fun launchRaw(key: String, raw: StreamSource) {
            if (key in chosen || key in failedKeys) return
            chosen += key
            val initialSource = raw.toDownloadSource()
            candidates[key] = DownloadCandidate(
                source = initialSource,
                height = SourceMetadataParser.qualityInfo(raw.qualityLabel).height ?: 0,
                heights = emptyList(),
                pending = true,
            )
            candidateOrder[key] = nextCandidateOrder++
            pendingKeys += key
            pendingWork = pendingKeys.size
            val job = launch {
                val resolvedRaw = if (raw.resolverKey.isNullOrBlank()) {
                    raw
                } else if (anime) {
                    animeResolvePermits.withPermit {
                        withTimeoutOrNull(ANIME_RESOLVER_TIMEOUT_MILLIS) {
                            (attempt { providerManager.resolve(raw) } as? ProviderResult.Success)?.value
                        }
                    }
                } else {
                    (attempt { providerManager.resolve(raw) } as? ProviderResult.Success)?.value
                }
                val resolved = resolvedRaw?.let { value ->
                    // Some resolvers return a fresh StreamSource without copying the route's tags.
                    value.copy(
                        language = value.language ?: raw.language,
                        qualityLabel = value.qualityLabel ?: raw.qualityLabel,
                        subtitles = value.subtitles.ifEmpty { raw.subtitles },
                    )
                }
                val usable = resolved?.takeIf { it.kind in DownloadPlanner.nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind) }
                if (usable == null) {
                    // Vidmoly/Fsvid HTML is often obfuscated: when direct extraction leaves the embed page
                    // URL, capture its real HLS through the WebView bridge instead of discarding the reader.
                    if (anime && resolved != null && resolved.kind == StreamKind.WEB_EMBED &&
                        embedCaptureBridge !== EmbedCaptureBridge.None &&
                        StreamMedia.isAllowedUrl(resolved.url, resolved.kind)
                    ) {
                        val nativeStreams = attempt { embedCaptureBridge.capture(resolved) }.orEmpty()
                            .filter { it.kind in DownloadPlanner.nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind) }
                            .distinctBy { it.url }
                            .take(MAX_CAPTURED_STREAMS_PER_ROUTE)
                        val probed = coroutineScope {
                            nativeStreams.map { stream ->
                                async {
                                    val inspected = if (stream.kind == StreamKind.HLS || stream.kind == StreamKind.DASH) {
                                        attempt { streamProbe.inspect(stream, durationSeconds) }
                                    } else {
                                        null
                                    }
                                    val language = SourceMetadataParser.inferLanguage(
                                        providerLanguage = stream.language ?: raw.language,
                                        label = stream.label,
                                        url = stream.url,
                                        subtitles = stream.subtitles,
                                        manifestAudioLanguages = inspected?.audioLanguages.orEmpty(),
                                        manifestSubtitleLanguages = inspected?.subtitleLanguages.orEmpty(),
                                    ) ?: raw.language
                                    ProbedStream(stream.copy(language = language), inspected)
                                }
                            }.awaitAll()
                        }
                        events.send(ProbeEvent.Captured(key, probed))
                    } else {
                        events.send(ProbeEvent.Resolved(key, null, null))
                    }
                    return@launch
                }
                val inspected = if (usable.kind == StreamKind.HLS || usable.kind == StreamKind.DASH) {
                    attempt { streamProbe.inspect(usable, durationSeconds) }
                } else {
                    null
                }
                val language = SourceMetadataParser.inferLanguage(
                    providerLanguage = usable.language,
                    label = usable.label,
                    url = usable.url,
                    subtitles = usable.subtitles,
                    manifestAudioLanguages = inspected?.audioLanguages.orEmpty(),
                    manifestSubtitleLanguages = inspected?.subtitleLanguages.orEmpty(),
                ) ?: initialSource.language
                events.send(ProbeEvent.Resolved(key, usable.copy(language = language), inspected))
            }
            workers += job
        }

        fun launchEmbed(raw: StreamSource) {
            val taskKey = embedTaskKeyOf(raw)
            if (taskKey in chosen || taskKey in failedKeys) return
            chosen += taskKey
            launchedEmbedCount++
            launchedEmbedByGroup[embedGroupKey(raw)] = (launchedEmbedByGroup[embedGroupKey(raw)] ?: 0) + 1
            candidates[taskKey] = DownloadCandidate(
                source = raw.toDownloadSource(),
                height = SourceMetadataParser.qualityInfo(raw.qualityLabel).height ?: 0,
                heights = emptyList(),
                pending = true,
            )
            candidateOrder[taskKey] = nextCandidateOrder++
            pendingKeys += taskKey
            pendingWork = pendingKeys.size
            val job = launch {
                val nativeStreams = attempt { embedCaptureBridge.capture(raw) }.orEmpty()
                    .filter { it.kind in DownloadPlanner.nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind) }
                    .distinctBy { it.url }
                    .take(MAX_CAPTURED_STREAMS_PER_ROUTE)
                val probed = coroutineScope {
                    nativeStreams.map { stream ->
                        async {
                            val enriched = stream.copy(
                                qualityLabel = stream.qualityLabel ?: raw.qualityLabel,
                                subtitles = stream.subtitles.ifEmpty { raw.subtitles },
                            )
                            val inspected = if (enriched.kind == StreamKind.HLS || enriched.kind == StreamKind.DASH) {
                                attempt { streamProbe.inspect(enriched, durationSeconds) }
                            } else {
                                null
                            }
                            val language = SourceMetadataParser.inferLanguage(
                                providerLanguage = enriched.language ?: raw.language,
                                label = enriched.label,
                                url = enriched.url,
                                subtitles = enriched.subtitles,
                                manifestAudioLanguages = inspected?.audioLanguages.orEmpty(),
                                manifestSubtitleLanguages = inspected?.subtitleLanguages.orEmpty(),
                            ) ?: enriched.language
                            ProbedStream(enriched.copy(language = language), inspected)
                        }
                    }.awaitAll()
                }
                events.send(ProbeEvent.Captured(taskKey, probed))
            }
            workers += job
        }

        fun launchEmbeds(limit: Int = MAX_EMBED_ROUTES_PER_PROBE, allowUnknown: Boolean = true) {
            if (embedCaptureBridge === EmbedCaptureBridge.None || launchedEmbedCount >= limit) return
            for (raw in embedLaunchOrder(embedOrder.values.toList())) {
                if (launchedEmbedCount >= limit) break
                val taskKey = embedTaskKeyOf(raw)
                val group = embedGroupKey(raw)
                if (!allowUnknown && group == "__unknown__") continue
                val groupCap = if (group == "__unknown__") MAX_UNKNOWN_EMBED_LAUNCHES else MAX_EMBED_LAUNCHES_PER_GROUP
                if ((launchedEmbedByGroup[group] ?: 0) >= groupCap) continue
                if (taskKey !in chosen && taskKey !in failedKeys) launchEmbed(raw)
            }
        }

        fun chooseAnimeFallback(): Boolean {
            if (!anime) return false
            var launched = false
            rawOrder.entries
                .groupBy { languageKey(it.value.language.orEmpty()) }
                .forEach { (language, group) ->
                    val covered = candidates.values.any {
                        languageKey(it.source.language.orEmpty()) == language
                    }
                    if (covered) return@forEach
                    val next = group.firstOrNull { it.key !in chosen && it.key !in failedKeys } ?: return@forEach
                    launchRaw(next.key, next.value)
                    launched = true
                }
            return launched
        }

        var result: DownloadProbe? = null
        while (result == null) {
            when (val event = events.receive()) {
                is ProbeEvent.Streams -> {
                    if (!animeChosen) {
                        register(event.sources)
                        if (anime && !includeAlternatives) {
                            val all = rawOrder.entries.toList()
                            val vidmoly = all.filter { SourceRanking.isVidmoly(it.value) }
                            val animeSama = all.filter { it.value.providerId == SourceRanking.ANIME_SAMA_PROVIDER_ID }
                            if (vidmoly.isNotEmpty()) {
                                // Vidmoly is the anime player to take: stop browsing the other sources right away.
                                animeChosen = true
                                // One Vidmoly reader per language first: Anime-Sama's rate limiter spaces
                                // liens.php calls by 3 s, so queuing every mirror slows the initial answer.
                                vidmoly.groupBy { languageKey(it.value.language.orEmpty()) }.values.forEach { group ->
                                    val (key, source) = group.first()
                                    launchRaw(key, source)
                                }
                                streamsDone = true
                                streamJob.cancel()
                                emitProgress()
                            } else if (animeSama.isNotEmpty()) {
                                // Anime-Sama answered: its best reader per language, without waiting for other providers.
                                animeChosen = true
                                animeSama.groupBy { languageKey(it.value.language.orEmpty()) }.values.forEach { group ->
                                    val (key, source) = group.first()
                                    launchRaw(key, source)
                                }
                                streamsDone = true
                                streamJob.cancel()
                                emitProgress()
                            }
                        } else {
                            val newOnes = rawOrder.entries.filter { it.key !in chosen && it.key !in failedKeys }
                            newOnes.forEach { (key, source) -> launchRaw(key, source) }
                            // Only launch embeds immediately once the source list is complete; early fast
                            // providers (untagged BingeBang/StreamBert) otherwise monopolize the WebViews before
                            // tagged VF/VOSTFR/MULTI routes from slower providers have been collected.
                            if (event.done) launchEmbeds(allowUnknown = embedSettled)
                            if (newOnes.isNotEmpty()) emitProgress()
                        }
                    }
                    if (event.done) streamsDone = true
                }
                ProbeEvent.StreamsFinished -> {
                    streamsDone = true
                    if (!anime) launchEmbeds(allowUnknown = false)
                }
                ProbeEvent.EmbedBatchReady -> if (!anime && !deadlineReached) {
                    embedSettled = true
                    launchEmbeds()
                }
                ProbeEvent.GraceElapsed -> {
                    AppLog.info("DarkFlixProbe", "GRACE raw=${rawOrder.size} embeds=${embedOrder.size} pending=${candidates.values.count { it.pending }} pendingLangs=${candidates.values.filter { it.pending }.groupingBy { it.source.language ?: "null" }.eachCount()} keptLangs=${candidates.values.filter { !it.pending }.groupingBy { it.source.language ?: "null" }.eachCount()}")
                    // Bounded window reached: stop late providers and unfinished probes/captures, keep what resolved.
                    deadlineReached = true
                    streamsDone = true
                    streamJob.cancel()
                    candidates.filterValues { it.pending }.keys.toList().forEach { key ->
                        candidates.remove(key)
                        candidateOrder.remove(key)
                        chosen -= key
                        failedKeys += key
                    }
                    pendingKeys.clear()
                    pendingWork = 0
                    workers.forEach { it.cancel() }
                    workers.clear()
                    embedStarterJob?.cancel()
                    emitProgress()
                }
                is ProbeEvent.Resolved -> {
                    if (pendingKeys.remove(event.key)) {
                        pendingWork = pendingKeys.size
                        val usable = event.source
                        if (usable == null) {
                            candidates.remove(event.key)
                            failedKeys += event.key
                            emitProgress()
                        } else {
                            candidates[event.key] = toCandidate(usable, event.inspected)
                            emitProgress()
                        }
                    }
                }
                is ProbeEvent.Captured -> {
                    if (pendingKeys.remove(event.key)) {
                        pendingWork = pendingKeys.size
                        candidates.remove(event.key)
                        candidateOrder.remove(event.key)
                        if (event.results.isEmpty()) {
                            failedKeys += event.key
                        } else {
                            event.results.forEachIndexed { index, captured ->
                                val childKey = "${event.key}#$index"
                                candidates[childKey] = toCandidate(captured.source, captured.inspected)
                                candidateOrder[childKey] = nextCandidateOrder++
                            }
                        }
                        emitProgress()
                    }
                }
            }
            // Anime fast path: stop as soon as every language we launched has at least one resolved
            // candidate. Remaining pending jobs are then only slower mirrors of already-covered languages
            // and must not hold the resolution spinner (or the Confirm button) hostage.
            if (anime && animeChosen && !deadlineReached && result == null && pendingWork > 0) {
                val readyLanguages = candidates.values.filter { !it.pending }.map { languageKey(it.source.language.orEmpty()) }.toSet()
                val stillPendingLanguages = candidates.values.filter { it.pending }.map { languageKey(it.source.language.orEmpty()) }.toSet()
                if (readyLanguages.isNotEmpty() && stillPendingLanguages.all { it in readyLanguages }) {
                    candidates.filterValues { it.pending }.keys.toList().forEach { key ->
                        candidates.remove(key)
                        candidateOrder.remove(key)
                        pendingKeys.remove(key)
                    }
                    pendingWork = pendingKeys.size
                    workers.forEach { it.cancel() }
                    workers.clear()
                    result = currentProbe()
                }
            }
            if (result == null && streamsDone && pendingWork == 0) {
                val fallbackLaunched = if (deadlineReached) false else chooseAnimeFallback()
                when {
                    deadlineReached -> result = currentProbe()
                    fallbackLaunched -> Unit
                    // Normal anime path stays instant: only capture embeds when no native/resolved stream worked.
                    anime && candidates.isEmpty() && !animeEmbedFallbackTried && embedOrder.isNotEmpty() -> {
                        animeEmbedFallbackTried = true
                        launchEmbeds(MAX_ANIME_EMBED_ROUTES_PER_PROBE)
                        if (pendingWork == 0) result = currentProbe()
                    }
                    else -> result = currentProbe()
                }
            }
        }
        streamJob.cancel()
        graceJob.cancel()
        embedStarterJob?.cancel()
        workers.forEach { it.cancel() }
        if (!result.isEmpty) onProgress(result)
        result
    }

    /**
     * Resolves a downloadable stream for [media], [season] and [episode] at the requested [quality]
     * and queues it. A [probe] made for the same piece is reused as is; otherwise the providers are
     * asked again. Re-enqueueing a title already queued, downloading or completed is a no-op; a failed
     * one is queued again.
     */
    suspend fun enqueue(
        media: Media,
        season: Season?,
        episode: Episode?,
        quality: DownloadQuality,
        providerManager: ProviderManager,
        probe: DownloadProbe? = null,
        language: String? = null,
    ): EnqueueResult {
        val id = downloadId(media.id, season?.id, episode?.id)
        val existing = dao.download(id)
        if (existing != null) {
            val status = existing.toDomain().status
            if (status != DownloadStatus.FAILED) return EnqueueResult.AlreadyPresent(status)
        }
        if (!hasFreeSpace()) return EnqueueResult.Failed(AppStrings.get(Texts.download_no_space))

        val usableProbe = probe?.takeIf { it.key == id && !it.isEmpty }
        val chosenProbe = usableProbe ?: DownloadProbe(
            mediaId = media.id,
            seasonId = season?.id,
            episodeId = episode?.id,
            candidates = resolvedCandidates(media, season, episode, providerManager).sortedWith(bestFirst(media.type)),
        )
        val candidate = chosenProbe.select(quality, language)
            ?: return EnqueueResult.Failed(
                AppStrings.get(if (language != null) Texts.download_language_unavailable else Texts.download_no_source),
            )
        val resolved = candidate.source
        if (resolved.kind !in DownloadPlanner.nativeKinds || !StreamMedia.isAllowedUrl(resolved.url, resolved.kind)) {
            return EnqueueResult.Failed(AppStrings.get(Texts.download_no_source))
        }

        // No episode lists: each episode has its row, and every progress update decodes all of them.
        // Without seasons, the library also keeps the list it already knows when this title is played.
        val seasonSnapshot = season?.copy(episodes = emptyList())
        val mediaSnapshot = media.copy(seasons = emptyList())
        val payload = DownloadPayload(
            media = mediaSnapshot,
            season = seasonSnapshot,
            episode = episode,
            // Store the chosen real height so a retry asks the engine for the same variant.
            source = resolved.copy(qualityLabel = candidate.qualityLabel ?: resolved.qualityLabel),
            skipTimes = fetchSkipTimes(media, episode),
        )
        val now = clock()
        val entity = DownloadEntity(
            id = id,
            mediaId = media.id,
            seasonId = season?.id,
            episodeId = episode?.id,
            seasonNumber = season?.number ?: episode?.seasonNumber,
            episodeNumber = episode?.number,
            title = media.title,
            episodeTitle = episode?.title?.takeIf { it.isNotBlank() },
            posterUrl = episode?.posterUrl ?: seasonSnapshot?.posterUrl ?: media.posterUrl ?: media.catalogPosterUrl,
            qualityLabel = candidate.qualityLabel ?: DownloadPlanner.qualityLabel(resolved.toStreamSource(), quality),
            status = DownloadStatus.QUEUED.name,
            bytesDownloaded = 0L,
            totalBytes = -1L,
            percentDownloaded = 0,
            errorMessage = null,
            payload = json.encodeToString(DownloadPayload.serializer(), payload),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        dao.upsert(entity)
        discardReplaced(existing?.let { decodePayload(it.payload) }, payload, id)
        engine.enqueue(payload.toDownloadTask(id).copy(height = candidate.height.takeIf { it > 0 }))
        return EnqueueResult.Queued(id)
    }

    /**
     * Queues a failed download again. When streaming providers are available, the source is resolved
     * freshly first: signed links expire and hosts rotate them, so replaying the stored URL would fail
     * again. The same language and resolution are kept, preferring a reader and a host that have not
     * failed for this title lately, then another reader/URL than the one that just failed. Falls back
     * to the stored source when no fresh candidate can be found.
     */
    suspend fun retry(id: String) {
        val row = dao.download(id) ?: return
        if (row.status == DownloadStatus.COMPLETED.name) return
        val payload = decodePayload(row.payload) ?: return
        engine.cancelScheduledRetry(id)
        if (!hasFreeSpace()) {
            dao.updateStatus(
                id = id,
                status = DownloadStatus.FAILED.name,
                bytesDownloaded = row.bytesDownloaded,
                totalBytes = row.totalBytes,
                percentDownloaded = row.percentDownloaded,
                errorMessage = AppStrings.get(Texts.download_no_space),
                updatedAt = clock(),
            )
            return
        }
        // A full disk says nothing about the reader.
        if (row.errorMessage != AppStrings.get(Texts.download_no_space)) failures.remember(row.mediaId, readerKey(payload.source), hostOf(payload.source.url))
        val manager = providerManager
        val refreshed = if (manager != null) {
            attempt { freshPayload(payload, manager, failed = payload.source) }
        } else {
            null
        }
        val chosen = refreshed ?: payload
        val source = chosen.source
        val now = clock()
        val encoded = json.encodeToString(DownloadPayload.serializer(), chosen)
        val updated = row.copy(
            qualityLabel = source.qualityLabel?.takeIf { it.isNotBlank() } ?: row.qualityLabel,
            status = DownloadStatus.QUEUED.name,
            bytesDownloaded = 0L,
            totalBytes = -1L,
            percentDownloaded = 0,
            errorMessage = null,
            payload = encoded,
            updatedAt = now,
        )
        retryWrites.withLock {
            // Looking for a link takes seconds: the download may have been removed or replaced meanwhile.
            val current = dao.download(id) ?: return
            if (current.createdAt != row.createdAt || current.payload != row.payload) return
            if (current.status == DownloadStatus.COMPLETED.name) return
            dao.upsert(updated)
            discardReplaced(payload, chosen, id)
            engine.enqueue(chosen.toDownloadTask(row.id))
        }
    }

    private fun discardReplaced(previous: DownloadPayload?, next: DownloadPayload, id: String) {
        if (previous == null) return
        val old = previous.toDownloadTask(id)
        val new = next.toDownloadTask(id)
        // The stored playlist was narrowed to a height and a language: another choice cannot reuse it.
        if (old.url != new.url || old.kind != new.kind || old.height != new.height || old.language != new.language) {
            engine.discardContent(id)
        }
    }

    private fun readerKey(source: DownloadSource): String = "${source.providerId}|${source.id}"

    private fun hostOf(url: String): String? = url.toHttpUrlOrNull()?.host

    private fun hasFreeSpace(): Boolean = engine.availableBytes() >= MIN_FREE_BYTES

    /** Same title/episode with a freshly resolved source at the stored language and quality. */
    private suspend fun freshPayload(
        payload: DownloadPayload,
        manager: ProviderManager,
        failed: DownloadSource,
    ): DownloadPayload? {
        // Resolve every reader (not only Vidmoly) so a broken host can be replaced by another one.
        val probe = probeWithOptions(
            media = payload.media,
            season = payload.season,
            episode = payload.episode,
            providerManager = manager,
            includeAlternatives = true,
            onProgress = {},
        )
        if (probe.isEmpty) return null
        val language = failed.language
        val pool = (if (language == null) probe.candidates.filter { it.language == null } else probe.candidatesFor(language))
            .filter { !it.pending }
        if (pool.isEmpty()) return null
        val quality = DownloadQuality(SourceMetadataParser.qualityInfo(failed.qualityLabel).height)
        val selected = selectRefreshCandidate(pool, quality, failed, failures.recent(payload.media.id)) ?: return null
        val source = selected.source.copy(
            qualityLabel = selected.qualityLabel ?: selected.source.qualityLabel,
        )
        return payload.copy(source = source)
    }

    /**
     * Picks the height closest to [quality] like [DownloadProbe.select], over every reader of [pool]:
     * avoiding one that failed, for this episode or another one of the title, never lowers the quality.
     * Among the readers of that height, takes one that has not failed lately on a host that has not
     * either, else one that has not failed. When every one has, another reader than the last [failed]
     * one, then any other URL (fresh signed link), then the same source again.
     * The chosen candidate is narrowed to the selected height so the engine keeps that variant.
     */
    private fun selectRefreshCandidate(
        pool: List<DownloadCandidate>,
        quality: DownloadQuality,
        failed: DownloadSource,
        recent: List<Failure>,
    ): DownloadCandidate? {
        if (pool.isEmpty()) return null
        fun sameReader(candidate: DownloadCandidate): Boolean =
            candidate.source.providerId == failed.providerId && candidate.source.id == failed.id
        val offered = pool.flatMap { it.availableHeights }.distinct()
        val chosenHeight = quality.height?.let { target ->
            if (target in offered) {
                target
            } else {
                offered.filter { it < target }.maxOrNull() ?: offered.filter { it > target }.minOrNull()
            }
        }
        val atHeight = if (chosenHeight == null) pool else pool.filter { chosenHeight in it.availableHeights }
        fun selectIn(candidates: List<DownloadCandidate>): DownloadCandidate? {
            val best = candidates.firstOrNull() ?: return null
            return if (chosenHeight == null) {
                best.copy(heights = best.availableHeights)
            } else {
                best.copy(height = chosenHeight, heights = listOf(chosenHeight))
            }
        }
        val failedReaders = recent.map { it.reader }.toSet()
        val failedHosts = recent.mapNotNull { it.host }.toSet()
        val untriedReader = atHeight.filter { readerKey(it.source) !in failedReaders }
        val untriedHost = untriedReader.filter { hostOf(it.source.url) !in failedHosts }
        val differentReader = atHeight.filterNot(::sameReader)
        val differentUrl = atHeight.filter { it.source.url != failed.url }
        return selectIn(untriedHost)
            ?: selectIn(untriedReader)
            ?: selectIn(differentReader.filter { it.source.url != failed.url })
            ?: selectIn(differentReader)
            ?: selectIn(differentUrl)
            ?: selectIn(atHeight)
    }

    /** Pauses an active download; the engine reports the PAUSED state back. */
    fun pause(id: String) {
        engine.pause(id)
    }

    /** Resumes a paused download; the engine reports the new state back. */
    fun resume(id: String) {
        engine.resume(id)
    }

    /** Deletes the download and its cached media. */
    suspend fun remove(id: String) {
        retryWrites.withLock {
            engine.remove(id)
            dao.delete(id)
        }
    }

    /**
     * The offline playback session of a completed download, starting at [startPositionMs]. Null
     * while the download is not complete or its snapshot cannot be read.
     */
    suspend fun playbackRequest(id: String, startPositionMs: Long): PlaybackRequest? {
        val row = dao.download(id) ?: return null
        if (row.status != DownloadStatus.COMPLETED.name) return null
        val payload = decodePayload(row.payload) ?: return null
        return payload.toPlaybackRequest(startPositionMs)
    }

    /**
     * The completed download played after/before [currentId] in [direction], among the completed
     * episodes of the same title ordered by season, then episode. Null for a film, a missing row or
     * when there is none on that side. Never touches the network: offline "next" only uses the table.
     */
    suspend fun adjacentCompleted(currentId: String, direction: EpisodeDirection): DownloadItem? {
        val current = dao.download(currentId)?.toDomain() ?: return null
        if (current.episodeId == null) return null
        val rows = dao.downloadsForMedia(current.mediaId).first().map { it.toDomain() }
        return adjacentCompleted(rows, currentId, direction)
    }

    /** Active downloads to re-queue when the app starts (their engine index may be gone). */
    suspend fun activeTasks(): List<DownloadTask> = dao.all().mapNotNull { row ->
        if (row.status !in ACTIVE_STATUSES) return@mapNotNull null
        val payload = decodePayload(row.payload) ?: return@mapNotNull null
        payload.toDownloadTask(row.id)
    }

    private fun DownloadPayload.toDownloadTask(id: String): DownloadTask = DownloadTask(
        id = id,
        url = source.url,
        kind = source.kind,
        headers = source.headers,
        height = SourceMetadataParser.qualityInfo(source.qualityLabel).height,
        subtitles = source.subtitles.map { it.url }.filter { StreamMedia.isAllowedUrl(it, StreamKind.PROGRESSIVE) },
        language = source.language,
    )

    // ------------------------------------------------------------ engine callbacks

    suspend fun updateFromEngine(
        id: String,
        status: DownloadStatus,
        bytesDownloaded: Long,
        totalBytes: Long,
        errorMessage: String?,
        percentDownloaded: Int = 0,
    ) {
        dao.updateStatus(
            id = id,
            status = status.name,
            bytesDownloaded = bytesDownloaded.coerceAtLeast(0L),
            totalBytes = totalBytes,
            percentDownloaded = percentDownloaded.coerceIn(0, 100),
            errorMessage = errorMessage,
            updatedAt = clock(),
        )
    }

    suspend fun onEngineRemoved(id: String) {
        dao.delete(id)
    }

    // ------------------------------------------------------------ helpers

    /** Streams of every enabled provider, with the resolvable ones resolved, best height first. */
    private suspend fun resolvedCandidates(
        media: Media,
        season: Season?,
        episode: Episode?,
        providerManager: ProviderManager,
    ): List<DownloadCandidate> {
        val raw = try {
            providerManager.streams(media, season, episode).last().sources
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val playable = raw.filter { it.isPlayable && StreamMedia.isAllowedUrl(it.url, it.kind) }
        val direct = playable.filter { it.kind in DownloadPlanner.nativeKinds && it.resolverKey.isNullOrBlank() }
        // Web embeds and streams behind a resolver are resolved concurrently: their final URL may be
        // HLS, DASH or progressive and cannot be downloaded otherwise.
        val toResolve = playable.filter { !it.resolverKey.isNullOrBlank() }
        val resolved = if (toResolve.isEmpty()) {
            emptyList()
        } else {
            coroutineScope {
                toResolve.map { source ->
                    async { (attempt { providerManager.resolve(source) } as? ProviderResult.Success)?.value }
                }.awaitAll()
            }.filterNotNull().filter { it.kind in DownloadPlanner.nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind) }
        }
        val embedRoutes = playable.filter { it.kind == StreamKind.WEB_EMBED && it.resolverKey.isNullOrBlank() }
        val captured = if (embedRoutes.isEmpty() || embedCaptureBridge === EmbedCaptureBridge.None) {
            emptyList()
        } else {
            coroutineScope {
                embedLaunchOrder(embedRoutes).take(MAX_EMBED_ROUTES_PER_PROBE).map { route ->
                    async {
                        withTimeoutOrNull(EMBED_BATCH_TIMEOUT_MILLIS) { attempt { embedCaptureBridge.capture(route) }.orEmpty() }.orEmpty()
                    }
                }.awaitAll().flatten()
            }.filter { it.kind in DownloadPlanner.nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind) }
        }
        return (direct + resolved + captured)
            .distinctBy { "${it.kind.name}|${it.url}|${it.language.orEmpty()}" }
            .map { source ->
                DownloadCandidate(source.toDownloadSource(), SourceMetadataParser.qualityInfo(source.qualityLabel).height ?: 0)
            }
    }

    /** AniSkip intervals of an anime episode, when its provider gave a MyAnimeList id. Never fails. */
    private suspend fun fetchSkipTimes(media: Media, episode: Episode?): List<SkipTime> {
        val malId = media.externalIds.malId
        if (episode == null || media.type != MediaType.ANIME || malId.isNullOrBlank()) return emptyList()
        return attempt { skipTimesSource.fetch(malId, episode.number) }.orEmpty()
    }

    private fun StreamSource.toDownloadSource(): DownloadSource {
        val detectedLanguage = SourceMetadataParser.inferLanguage(
            providerLanguage = language,
            label = label,
            url = url,
            subtitles = subtitles,
        ) ?: language?.trim()?.takeIf { it.isNotEmpty() && it != "?" }
        return DownloadSource(
            providerId = providerId,
            id = id,
            label = label,
            url = url,
            kind = kind,
            qualityLabel = qualityLabel,
            language = detectedLanguage,
            subtitles = subtitles.map { DownloadSubtitle(it.url, it.language, it.label, it.mimeType) },
            headers = headers,
        )
    }

    private suspend fun <T> attempt(block: suspend () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private fun decodePayload(payload: String): DownloadPayload? =
        runCatching { json.decodeFromString(DownloadPayload.serializer(), payload) }.getOrNull()

    private fun DownloadEntity.toDomain(): DownloadItem {
        val decoded = decodePayload(payload)
        val snapshot = decoded?.media
        return DownloadItem(
            id = id,
            mediaId = mediaId,
            seasonId = seasonId,
            episodeId = episodeId,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            title = title,
            episodeTitle = episodeTitle,
            posterUrl = posterUrl,
            qualityLabel = qualityLabel,
            status = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.FAILED),
            bytesDownloaded = bytesDownloaded,
            totalBytes = totalBytes,
            percentDownloaded = percentDownloaded,
            errorMessage = errorMessage,
            createdAt = createdAt,
            updatedAt = updatedAt,
            mediaType = snapshot?.type,
            backdropUrl = snapshot?.backdropUrl,
            language = decoded?.source?.language?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    companion object {
        /** Hard collection window for films/series; partial languages and heights are shown from the start. */
        const val DEFAULT_PROBE_GRACE_MILLIS = 12_000L

        private const val EMBED_BATCH_TIMEOUT_MILLIS = 8_000L
        private const val EMBED_INITIAL_SETTLE_MILLIS = 1_800L
        private const val MAX_EMBED_ROUTES_PER_PROBE = 8
        private const val MAX_EMBED_LAUNCHES_PER_GROUP = 3
        private const val MAX_UNKNOWN_EMBED_LAUNCHES = 2
        private const val MAX_ANIME_EMBED_ROUTES_PER_PROBE = 6
        private const val MAX_CAPTURED_STREAMS_PER_ROUTE = 8

        /** Hard upper bound for an anime probe including sequential reader fallbacks. */
        const val DEFAULT_ANIME_PROBE_DEADLINE_MILLIS = 14_000L
        private const val ANIME_RESOLVER_TIMEOUT_MILLIS = 12_000L

        /** Floor below which nothing is queued: a stream's size is rarely known before it is fetched. */
        private const val MIN_FREE_BYTES = 500L * 1024 * 1024

        private val ACTIVE_STATUSES = setOf(
            DownloadStatus.QUEUED.name,
            DownloadStatus.DOWNLOADING.name,
            DownloadStatus.PAUSED.name,
        )

        /**
         * Best candidate first: known heights descending, unknown heights last; for an anime, Vidmoly
         * then the other Anime-Sama readers come first between equal heights. Provider order for ties.
         */
        private fun bestFirst(mediaType: MediaType?): Comparator<DownloadCandidate> =
            compareBy<DownloadCandidate> { if (it.height > 0) 0 else 1 }
                .thenByDescending { it.height }
                .thenBy {
                    if (mediaType == MediaType.ANIME) {
                        SourceRanking.animeTier(it.source.providerId, it.source.label, it.source.url)
                    } else {
                        0
                    }
                }

        /**
         * The completed download next to [currentId] in [direction], from [rows] (every download of the
         * title): completed episodes only, ordered by season then episode, then creation time.
         */
        fun adjacentCompleted(rows: List<DownloadItem>, currentId: String, direction: EpisodeDirection): DownloadItem? {
            val current = rows.firstOrNull { it.id == currentId } ?: return null
            if (current.episodeId == null) return null
            val episodes = rows.filter { it.mediaId == current.mediaId && it.isCompleted && it.episodeId != null }
                .sortedWith(
                    compareBy<DownloadItem> { it.seasonNumber ?: 0 }
                        .thenBy { it.episodeNumber ?: 0 }
                        .thenBy { it.createdAt },
                )
            val index = episodes.indexOfFirst { it.id == currentId }
            if (index < 0) return null
            return episodes.getOrNull(index + direction.delta)
        }

        /** Stable id of a downloadable piece: the title for a film, the episode for a series. */
        fun downloadId(mediaId: String, seasonId: String?, episodeId: String?): String =
            if (episodeId == null) mediaId else "$mediaId|${seasonId.orEmpty()}|$episodeId"

        /** A repository with no storage, for platforms without downloads (desktop). */
        fun unavailable(): DownloadRepository = DownloadRepository(NoDownloadDao)
    }
}

internal data class Failure(val reader: String, val host: String?, val at: Long)

/** Readers that failed lately, per title; kept in memory only. */
internal class FailureMemory(private val clock: () -> Long) {
    private val failures = ConcurrentHashMap<String, List<Failure>>()

    fun remember(mediaId: String, reader: String, host: String?) {
        // Downloads of one title are retried concurrently: read and write in one step.
        failures.compute(mediaId) { _, old ->
            val now = clock()
            old.orEmpty().filter { now - it.at < FAILURE_MEMORY_MILLIS } + Failure(reader, host, now)
        }
    }

    fun recent(mediaId: String): List<Failure> {
        val now = clock()
        return failures[mediaId].orEmpty().filter { now - it.at < FAILURE_MEMORY_MILLIS }
    }

    private companion object {
        /** How long a failed reader or host is avoided: outages and blocks often outlast a few retries. */
        const val FAILURE_MEMORY_MILLIS = 30L * 60 * 1000
    }
}

/** Events driving a progressive download probe. */
private sealed interface ProbeEvent {
    data class Streams(val sources: List<StreamSource>, val done: Boolean) : ProbeEvent
    data object StreamsFinished : ProbeEvent
    data class Resolved(val key: String, val source: StreamSource?, val inspected: StreamProbeResult?) : ProbeEvent
    data class Captured(val key: String, val results: List<ProbedStream>) : ProbeEvent
    data object GraceElapsed : ProbeEvent
    data object EmbedBatchReady : ProbeEvent
}

private data class ProbedStream(val source: StreamSource, val inspected: StreamProbeResult?)

/** Empty [DownloadDao] backing [DownloadRepository.unavailable]. */
internal object NoDownloadDao : DownloadDao {
    override fun downloads(): Flow<List<DownloadEntity>> = kotlinx.coroutines.flow.flowOf(emptyList())

    override fun downloadsForMedia(mediaId: String): Flow<List<DownloadEntity>> = kotlinx.coroutines.flow.flowOf(emptyList())

    override suspend fun download(id: String): DownloadEntity? = null

    override suspend fun all(): List<DownloadEntity> = emptyList()

    override suspend fun upsert(item: DownloadEntity) = Unit

    override suspend fun updateStatus(
        id: String,
        status: String,
        bytesDownloaded: Long,
        totalBytes: Long,
        percentDownloaded: Int,
        errorMessage: String?,
        updatedAt: Long,
    ) = Unit

    override suspend fun delete(id: String) = Unit

    override suspend fun deleteForMedia(mediaId: String) = Unit
}
