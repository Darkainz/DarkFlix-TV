package com.darkflix.tv.download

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
import kotlinx.serialization.json.Json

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
    /** How long a film/series probe waits for slower providers once a usable source is probed. */
    private val probeGraceMillis: Long = DEFAULT_PROBE_GRACE_MILLIS,
    /**
     * Providers used to get a fresh link when a failed download is retried. Null keeps the stored
     * source (tests and platforms without streaming providers).
     */
    private val providerManager: ProviderManager? = null,
) {
    @Volatile
    private var engine: DownloadEngine = DownloadEngine.None

    /** Binds the platform engine once it exists (it is built over this repository). */
    fun attachEngine(engine: DownloadEngine) {
        this.engine = engine
    }

    /** Every download, newest titles first, episodes of a title in order. */
    val downloads: Flow<List<DownloadItem>> = dao.downloads().map { rows -> rows.map { it.toDomain() } }

    /** Downloads of one title, used to badge episodes and films already kept offline. */
    fun downloadsForMedia(mediaId: String): Flow<List<DownloadItem>> =
        dao.downloadsForMedia(mediaId).map { rows -> rows.map { it.toDomain() } }

    suspend fun item(id: String): DownloadItem? = dao.download(id)?.toDomain()

    /**
     * Finds the downloadable sources of this title/season/episode without waiting for every provider:
     * results arrive as providers answer ([onProgress] is called with growing snapshots). For an anime,
     * the Vidmoly player is chosen as soon as it is offered and the other sources are not browsed;
     * without Vidmoly, Anime-Sama's best reader per language is taken as soon as it answers. For films
     * and series, slower providers only get a short grace once a usable source is resolved and probed.
     * Each source's language is exposed before its resolution is read, then its real heights replace
     * the preliminary candidate. Never throws for a provider failure: an empty probe means nothing
     * can be downloaded.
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
        val durationSeconds = episode?.durationMinutes?.times(60)
        val rawOrder = LinkedHashMap<String, StreamSource>()
        val rawIndex = HashMap<String, Int>()
        val chosen = LinkedHashSet<String>()
        val failedKeys = mutableSetOf<String>()
        val candidates = LinkedHashMap<String, DownloadCandidate>()
        val workers = mutableListOf<Job>()
        var pendingWork = 0
        var streamsDone = false
        var animeChosen = false
        var graceJob: Job? = null

        fun rawKeyOf(source: StreamSource): String =
            "${source.providerId}|${source.id}|${source.resolverKey ?: source.url}"

        fun currentProbe(): DownloadProbe {
            val indexed = candidates.mapNotNull { (key, candidate) -> rawIndex[key]?.let { it to candidate } }
            val sorted = indexed.sortedWith(
                compareBy<Pair<Int, DownloadCandidate>> { if (it.second.height > 0) 0 else 1 }
                    .thenByDescending { it.second.height }
                    .thenBy {
                        if (anime) SourceRanking.animeTier(it.second.source.providerId, it.second.source.label, it.second.source.url) else 0
                    }
                    .thenBy { it.first },
            ).map { it.second }
                .distinctBy { candidate ->
                    if (candidate.pending) "pending|${candidate.source.providerId}|${candidate.source.language}" else "${candidate.source.kind.name}|${candidate.source.url}"
                }
            return DownloadProbe(
                mediaId = media.id,
                seasonId = season?.id,
                episodeId = episode?.id,
                candidates = sorted,
            )
        }

        fun emitProgress() {
            val snapshot = currentProbe()
            if (!snapshot.isEmpty) onProgress(snapshot)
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
                if (source.kind !in DownloadPlanner.nativeKinds && source.resolverKey.isNullOrBlank()) continue
                val key = rawKeyOf(source)
                if (key !in rawOrder) {
                    rawIndex[key] = rawOrder.size
                    rawOrder[key] = source
                }
            }
        }

        fun launchRaw(key: String, raw: StreamSource) {
            if (key in chosen) return
            chosen += key
            candidates[key] = DownloadCandidate(
                source = raw.toDownloadSource(),
                height = SourceRanking.qualityHeight(raw.qualityLabel),
                heights = emptyList(),
                pending = true,
            )
            pendingWork++
            val job = launch {
                val resolved = if (raw.resolverKey.isNullOrBlank()) raw else {
                    (attempt { providerManager.resolve(raw) } as? ProviderResult.Success)?.value
                }
                val usable = resolved?.takeIf { it.kind in DownloadPlanner.nativeKinds && StreamMedia.isAllowedUrl(it.url, it.kind) }
                if (usable == null) {
                    events.send(ProbeEvent.Resolved(key, null, null))
                    return@launch
                }
                val inspected = if (usable.kind == StreamKind.HLS || usable.kind == StreamKind.DASH) {
                    attempt { streamProbe.inspect(usable, durationSeconds) }
                } else {
                    null
                }
                events.send(ProbeEvent.Resolved(key, usable, inspected))
            }
            workers += job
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
                                vidmoly.forEach { (key, source) -> launchRaw(key, source) }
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
                            if (newOnes.isNotEmpty()) emitProgress()
                        }
                    }
                    if (event.done) streamsDone = true
                }
                ProbeEvent.StreamsFinished -> streamsDone = true
                ProbeEvent.GraceElapsed -> {
                    // Slower providers and unfinished probes are dropped: enough was found already.
                    streamsDone = true
                    streamJob.cancel()
                    candidates.filterValues { it.pending }.keys.toList().forEach { key ->
                        candidates.remove(key)
                        chosen -= key
                        failedKeys += key
                    }
                    pendingWork = 0
                    workers.forEach { it.cancel() }
                    workers.clear()
                    emitProgress()
                }
                is ProbeEvent.Resolved -> {
                    pendingWork--
                    val usable = event.source
                    if (usable == null) {
                        candidates.remove(event.key)
                        failedKeys += event.key
                        emitProgress()
                    } else {
                        val real = event.inspected?.let { inspected ->
                            inspected.heights.filter { it > 0 }
                                .ifEmpty { listOfNotNull(inspected.height.takeIf { it > 0 }) }
                                .distinct()
                                .sortedDescending()
                        }.orEmpty()
                        val heights = real.ifEmpty {
                            listOfNotNull(SourceRanking.qualityHeight(usable.qualityLabel).takeIf { it > 0 })
                        }
                        candidates[event.key] = DownloadCandidate(
                            source = usable.toDownloadSource(),
                            height = heights.firstOrNull() ?: 0,
                            heights = heights,
                            pending = false,
                        )
                        emitProgress()
                        // Once a real resolution is known, slower providers only get a short grace.
                        if (!includeAlternatives && !streamsDone && graceJob?.isActive != true) {
                            graceJob = launch {
                                delay(probeGraceMillis)
                                events.send(ProbeEvent.GraceElapsed)
                            }
                        }
                    }
                }
            }
            if (streamsDone && pendingWork == 0) {
                if (!chooseAnimeFallback()) result = currentProbe()
            }
        }
        streamJob.cancel()
        graceJob?.cancel()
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

        val seasonSnapshot = season?.let { snapshotSeason(it, episode) }
        val mediaSnapshot = media.copy(seasons = listOfNotNull(seasonSnapshot))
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
        engine.enqueue(DownloadTask(id, resolved.url, resolved.kind, resolved.headers, candidate.height.takeIf { it > 0 }))
        return EnqueueResult.Queued(id)
    }

    /**
     * Queues a failed download again. When streaming providers are available, the source is resolved
     * freshly first: signed links expire and hosts rotate them, so replaying the stored URL would fail
     * again. The same language and resolution are kept, preferring another reader/URL over the one
     * that failed. Falls back to the stored source when no fresh candidate can be found.
     */
    suspend fun retry(id: String) {
        val row = dao.download(id) ?: return
        if (row.status == DownloadStatus.COMPLETED.name) return
        val payload = decodePayload(row.payload) ?: return
        engine.cancelScheduledRetry(id)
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
        dao.upsert(updated)
        engine.enqueue(chosen.toDownloadTask(row.id))
    }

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
        val pool = probe.candidatesFor(language).filter { !it.pending }
        if (pool.isEmpty()) return null
        val quality = DownloadQuality(SourceRanking.qualityHeight(failed.qualityLabel).takeIf { it > 0 })
        val selected = selectRefreshCandidate(pool, quality, failed) ?: return null
        val source = selected.source.copy(
            qualityLabel = selected.qualityLabel ?: selected.source.qualityLabel,
        )
        return payload.copy(source = source)
    }

    /**
     * Picks the candidate closest to [quality] like [DownloadProbe.select], preferring another reader
     * than the one that failed, then any other URL (fresh signed link), then the same source again.
     * The chosen candidate is narrowed to the selected height so the engine keeps that variant.
     */
    private fun selectRefreshCandidate(
        pool: List<DownloadCandidate>,
        quality: DownloadQuality,
        failed: DownloadSource,
    ): DownloadCandidate? {
        if (pool.isEmpty()) return null
        fun sameReader(candidate: DownloadCandidate): Boolean =
            candidate.source.providerId == failed.providerId && candidate.source.id == failed.id
        fun selectIn(candidates: List<DownloadCandidate>): DownloadCandidate? {
            if (candidates.isEmpty()) return null
            val best = candidates.first()
            val target = quality.height ?: return best.copy(heights = best.availableHeights)
            val heights = candidates.flatMap { it.availableHeights }.distinct()
            val chosenHeight = when {
                target in heights -> target
                else -> heights.filter { it in 1 until target }.maxOrNull()
                    ?: heights.filter { it > target }.minOrNull()
            } ?: return best.copy(heights = best.availableHeights)
            val candidate = candidates.firstOrNull { chosenHeight in it.availableHeights }
                ?: candidates.firstOrNull { it.height == chosenHeight }
                ?: best
            return candidate.copy(height = chosenHeight, heights = listOf(chosenHeight))
        }
        val differentReader = pool.filterNot(::sameReader)
        val differentUrl = pool.filter { it.source.url != failed.url }
        return selectIn(differentReader.filter { it.source.url != failed.url })
            ?: selectIn(differentReader)
            ?: selectIn(differentUrl)
            ?: selectIn(pool)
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
        engine.remove(id)
        dao.delete(id)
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
        height = SourceRanking.qualityHeight(source.qualityLabel).takeIf { it > 0 },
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
        return (direct + resolved)
            .distinctBy { it.kind.name + "|" + it.url }
            .map { source -> DownloadCandidate(source.toDownloadSource(), SourceRanking.qualityHeight(source.qualityLabel)) }
    }

    /** AniSkip intervals of an anime episode, when its provider gave a MyAnimeList id. Never fails. */
    private suspend fun fetchSkipTimes(media: Media, episode: Episode?): List<SkipTime> {
        val malId = media.externalIds.malId
        if (episode == null || media.type != MediaType.ANIME || malId.isNullOrBlank()) return emptyList()
        return attempt { skipTimesSource.fetch(malId, episode.number) }.orEmpty()
    }

    private fun StreamSource.toDownloadSource(): DownloadSource = DownloadSource(
        providerId = providerId,
        id = id,
        label = label,
        url = url,
        kind = kind,
        qualityLabel = qualityLabel,
        language = language,
        subtitles = subtitles.map { DownloadSubtitle(it.url, it.language, it.label, it.mimeType) },
        headers = headers,
    )

    private fun snapshotSeason(season: Season, episode: Episode?): Season {
        val episodes = when {
            episode == null -> season.episodes
            season.episodes.any { it.id == episode.id } -> season.episodes
            else -> season.episodes + episode
        }
        return season.copy(episodes = episodes)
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
        /** Grace given to slower providers once a film/series source is resolved and probed. */
        const val DEFAULT_PROBE_GRACE_MILLIS = 1_200L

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

/** Events driving a progressive download probe. */
private sealed interface ProbeEvent {
    data class Streams(val sources: List<StreamSource>, val done: Boolean) : ProbeEvent
    data object StreamsFinished : ProbeEvent
    data class Resolved(val key: String, val source: StreamSource?, val inspected: StreamProbeResult?) : ProbeEvent
    data object GraceElapsed : ProbeEvent
}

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
