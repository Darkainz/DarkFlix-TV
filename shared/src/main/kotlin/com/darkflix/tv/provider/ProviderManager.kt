package com.darkflix.tv.provider

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import com.darkflix.tv.core.ContentLanguage
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * Single entry point between the app and its content sources.
 *
 * - Fans every request out to the enabled providers that declare the needed capability, in parallel,
 *   each under its own timeout, so one slow or broken source never blocks the others.
 * - Streams partial results (search, streams) as providers answer: the UI shows results progressively.
 * - Merges identical titles coming from several providers with [MediaMerger].
 * - Caches catalog rows and searches in [ProviderCache].
 *
 * It knows nothing about any concrete provider: providers come from [ProviderRegistry].
 */
class ProviderManager(
    private val providers: List<MediaProvider>,
    private val settings: ProviderSettingsStore,
    private val cache: ProviderCache,
    private val json: Json = Json { ignoreUnknownKeys = true },
    /** Metadata language: part of every cache key here, so rows cached in one language never show in another. */
    private val language: () -> ContentLanguage = { ContentLanguage.FRENCH },
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    /** Receives (operation, provider id, elapsed ms) after every provider call; only for diagnostics. */
    private val onTiming: (operation: String, providerId: String, elapsedMillis: Long) -> Unit = { _, _, _ -> },
    /** Runs the lookups that outlive the screen that asked for them (see [lookUpRef]). */
    private val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    /**
     * Where answers are decoded, hashed and merged, so that the caller's thread (the UI thread, which also
     * draws on Windows) never does it. Tests on virtual time pass an empty context to stay on their own.
     */
    private val workContext: CoroutineContext = Dispatchers.Default,
) {
    init {
        val duplicates = providers.groupBy { it.info.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate provider ids: $duplicates" }
    }

    private val merger = MediaMerger(
        priorityOf = { id -> provider(id)?.info?.metadataPriority ?: 0 },
        preferredLanguage = { language().code },
    )
    private val mediaListSerializer = ListSerializer(Media.serializer())

    /** Title lookups in progress or done, by provider and item: a source is searched for an item only once. */
    private val refLookups = ConcurrentHashMap<String, Deferred<ProviderRef?>>()

    val allProviders: List<ProviderInfo> get() = providers.map { it.info }

    fun provider(id: String): MediaProvider? = providers.firstOrNull { it.info.id == id }

    fun isEnabled(id: String): Boolean = provider(id)?.let { settings.isEnabled(it.info) } ?: false

    fun statuses(): List<ProviderStatus> = providers.map { provider ->
        val info = provider.info
        ProviderStatus(
            info = info,
            enabled = settings.isEnabled(info),
            configValues = info.configFields.associate { it.key to settings.configValue(info.id, it.key) },
        )
    }

    fun setEnabled(id: String, enabled: Boolean) = settings.setEnabled(id, enabled)

    fun setConfigValue(id: String, key: String, value: String?) = settings.setConfigValue(id, key, value)

    private fun enabled(capability: ProviderCapability, types: Set<MediaType> = MediaType.entries.toSet()) =
        providers.filter { provider ->
            val info = provider.info
            capability in info.capabilities &&
                info.supportedTypes.any { it in types } &&
                settings.isEnabled(info) &&
                !(capability != ProviderCapability.STREAMS && primaryIsReady(info))
        }

    /** True when [info] stands in for a provider that is enabled and fully configured, so it steps aside. */
    private fun primaryIsReady(info: ProviderInfo): Boolean {
        val primary = info.standsInFor?.let(::provider)?.info ?: return false
        return settings.isEnabled(primary) &&
            primary.configFields.all { !settings.configValue(primary.id, it.key).isNullOrBlank() }
    }

    // ---------------------------------------------------------------- search

    /**
     * Global search across every enabled SEARCH provider. Emits a new [SearchProgress] each time a
     * provider answers; the last emission has [SearchProgress.done] = true.
     */
    fun search(query: String, types: Set<MediaType> = MediaType.entries.toSet()): Flow<SearchProgress> = channelFlow<SearchProgress> {
        val trimmed = query.trim()
        val active = enabled(ProviderCapability.SEARCH, types)
        if (trimmed.length < MIN_QUERY_LENGTH || active.isEmpty()) {
            send(SearchProgress(trimmed, emptyList(), emptySet(), emptyMap(), done = true, noProviders = active.isEmpty()))
            return@channelFlow
        }
        val cacheKey = "search:v3:${language().cacheTag}:${types.sorted().joinToString(",")}:${active.joinToString(",") { it.info.id }}:" +
            activeCacheIdentity(active) + ":" +
            MediaMerger.normalizeTitle(trimmed)
        readCachedList(cacheKey)?.let { cached ->
            send(SearchProgress(trimmed, cached, emptySet(), emptyMap(), done = true))
            return@channelFlow
        }

        val lock = Mutex()
        val raw = mutableListOf<Media>()
        val pending = active.map { it.info.id }.toMutableSet()
        val failures = mutableMapOf<String, ProviderError>()
        send(SearchProgress(trimmed, emptyList(), pending.toSet(), emptyMap(), done = false))

        coroutineScope {
            active.forEach { provider ->
                launch {
                    val result = call(provider) { search(trimmed, types) }
                    val progress = lock.withLock {
                        pending.remove(provider.info.id)
                        when (result) {
                            is ProviderResult.Success -> raw += result.value.filter { it.type in types }
                            is ProviderResult.Failure -> failures[provider.info.id] = result.error
                            ProviderResult.Unsupported -> Unit
                        }
                        SearchProgress(
                            query = trimmed,
                            results = rank(trimmed, merger.merge(raw)),
                            pendingProviders = pending.toSet(),
                            failures = failures.toMap(),
                            done = pending.isEmpty(),
                        )
                    }
                    send(progress)
                }
            }
        }
        lock.withLock {
            // Only cache complete, successful searches: a failed provider must be retried next time.
            if (failures.isEmpty()) writeCachedList(cacheKey, rank(trimmed, merger.merge(raw)), SEARCH_TTL)
        }
    }.flowOn(workContext)

    /** Relevance: exact title, then prefix, then contained; ties broken by number of sources. */
    private fun rank(query: String, items: List<Media>): List<Media> {
        val q = MediaMerger.normalizeTitle(query)
        fun score(media: Media): Int {
            val titles = (listOf(media.title) + media.alternativeTitles).map(MediaMerger::normalizeTitle)
            return when {
                titles.any { it == q } -> 3
                titles.any { it.startsWith(q) } -> 2
                titles.any { it.contains(q) } -> 1
                else -> 0
            }
        }
        return items.withIndex()
            .sortedWith(
                compareByDescending<IndexedValue<Media>> { score(it.value) }
                    .thenByDescending { it.value.sources.size }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    // ---------------------------------------------------------------- catalog

    /** One home row, merged across providers. Cached; [forceRefresh] bypasses the cache. */
    suspend fun catalog(section: CatalogSection, forceRefresh: Boolean = false): CatalogResult {
        val caller = currentCoroutineContext()[Job]
        return withContext(workContext) { loadCatalog(section, forceRefresh, caller) }
    }

    private suspend fun loadCatalog(section: CatalogSection, forceRefresh: Boolean, caller: Job?): CatalogResult {
        val active = enabled(ProviderCapability.CATALOG)
        if (active.isEmpty()) return CatalogResult(section, emptyList(), emptyMap())
        val cacheKey = "catalog:v3:${language().cacheTag}:${section.name}:${active.joinToString(",") { it.info.id }}:" +
            activeCacheIdentity(active)
        if (!forceRefresh) {
            readCachedList(cacheKey)?.let { return CatalogResult(section, it, emptyMap(), fromCache = true) }
        }
        // A row must not wait for the slowest source: once one provider has answered with items, the
        // others get a short grace period, then the row is shown with what has arrived.
        val results = awaitWithGrace<List<Media>>(
            caller = caller,
            providers = active,
            graceMillis = CATALOG_GRACE_MILLIS,
            isUseful = { result -> result.getOrNull()?.isNotEmpty() == true },
        ) { provider -> call(provider, label = "catalog:${section.name}") { catalog(section) } }
        val complete = results.none { (_, r) -> (r as? ProviderResult.Failure)?.error is ProviderError.Timeout }
        val failures = results.mapNotNull { (id, r) -> (r as? ProviderResult.Failure)?.let { id to it.error } }.toMap()
        // Interleave providers so one large catalogue does not push the others off the row.
        val lists = results.mapNotNull { (_, r) -> r.getOrNull() }
        val interleaved = buildList {
            val maxSize = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until maxSize) lists.forEach { list -> list.getOrNull(i)?.let(::add) }
        }
        val merged = merger.merge(interleaved).take(MAX_ROW_ITEMS)
        // A row missing a slow source is cached only briefly, so the next visit is instant but retries soon.
        if (merged.isNotEmpty()) writeCachedList(cacheKey, merged, if (complete) CATALOG_TTL else PARTIAL_CATALOG_TTL)
        return CatalogResult(section, merged, failures)
    }

    // ---------------------------------------------------------------- details

    /**
     * Full details: asks every enabled provider that knows [media], then, when [enrich] is true, lets
     * METADATA providers that do not know it yet match it by title (adds cast, backdrop, ratings).
     * The returned item keeps `media.id`, so navigation and the library stay stable.
     */
    suspend fun details(media: Media, enrich: Boolean = true): ProviderResult<Media> {
        val caller = currentCoroutineContext()[Job]
        return withContext(workContext) { loadDetails(media, enrich, caller) }
    }

    private suspend fun loadDetails(media: Media, enrich: Boolean, caller: Job?): ProviderResult<Media> {
        val detached = detachedScope(caller)
        try {
        return coroutineScope {
        val known = media.sources.mapNotNull { ref ->
            provider(ref.providerId)?.takeIf { settings.isEnabled(it.info) }?.let { it to ref }
        }
        val detailCalls = known.map { (provider, ref) -> async { call(provider) { details(ref) } } }
        // Matches found so far, by provider position, so the merge order stays the provider order.
        val enriched = ConcurrentHashMap<Int, Media>()
        val enrichCalls = if (enrich) {
            enabled(ProviderCapability.METADATA, setOf(media.type))
                .filter { candidate -> known.none { it.first.info.id == candidate.info.id } }
                .mapIndexed { index, provider -> detached.async { matchByTitle(provider, media)?.also { enriched[index] = it } } }
        } else {
            emptyList()
        }
        val detailResults = detailCalls.awaitAll()
        // Title matching (cast, backdrop, ratings) is a bonus: it never delays the page by more than a few seconds.
        withTimeoutOrNull(ENRICH_GRACE_MILLIS) { enrichCalls.awaitAll() }
        enrichCalls.forEach { it.cancel() }
        val found = detailResults.mapNotNull { it.getOrNull() } + enriched.toSortedMap().values
        if (found.isEmpty()) {
            val firstError = detailResults.firstNotNullOfOrNull { (it as? ProviderResult.Failure)?.error }
            return@coroutineScope if (firstError != null && known.isNotEmpty()) {
                ProviderResult.Failure(firstError)
            } else {
                prefetchRefs(media)
                ProviderResult.Success(media)
            }
        }
        val combined = merger.combine(listOf(media) + found).copy(id = media.id)
        prefetchRefs(combined)
        ProviderResult.Success(combined)
        }
        } finally {
            detached.cancel()
        }
    }

    /**
     * [media] with a synopsis in the app language, for a catalogue item shown as it was listed (the home
     * banner). Only the METADATA sources the item does not come from are searched by title, and only their
     * synopsis is taken: no details request, and no slow source (Anime-Sama). The item keeps its id and title,
     * and comes back unchanged when its synopsis is already right or no better one is found.
     */
    /** The language code synopses are wanted in, for whoever keeps one. */
    val contentLanguage: String get() = language().code

    suspend fun withLocalSynopsis(media: Media): Media = withContext(workContext) {
        val wanted = language().code
        fun isWanted(item: Media) = SynopsisSelector.isUsable(item.synopsis) &&
            SynopsisSelector.languageOf(SynopsisCandidate(item.synopsis, item.synopsisLanguage)) == wanted
        if (isWanted(media)) return@withContext media
        val others = enabled(ProviderCapability.METADATA, setOf(media.type))
            .filter { provider ->
                val info = provider.info
                ProviderCapability.SEARCH in info.capabilities && info.timeoutMillis == null && media.refFor(info.id) == null
            }
            .sortedByDescending { it.info.metadataPriority }
        for (provider in others) {
            val match = findByTitle(provider, media, tryOtherNames = true)?.takeIf(::isWanted) ?: continue
            return@withContext media.copy(synopsis = match.synopsis.trim(), synopsisLanguage = wanted)
        }
        media
    }

    private suspend fun matchByTitle(provider: MediaProvider, media: Media): Media? {
        val match = findByTitle(provider, media) ?: return null
        val ref = match.refFor(provider.info.id) ?: return match
        return call(provider) { details(ref) }.getOrNull() ?: match
    }

    /**
     * The result of [provider]'s own search that is the same title as [media], if any. With
     * [tryOtherNames], the title is followed by other names of the item when it finds nothing.
     */
    private suspend fun findByTitle(provider: MediaProvider, media: Media, tryOtherNames: Boolean = false): Media? {
        val queries = if (tryOtherNames) searchNames(media) else listOf(media.title)
        for (query in queries) {
            val candidates = call(provider) { search(query, setOf(media.type)) }.getOrNull().orEmpty()
            candidates.firstOrNull { merger.merge(listOf(media, it)).size == 1 }?.let { return it }
        }
        return null
    }

    /**
     * The title, then up to [MAX_OTHER_NAME_SEARCHES] other names written in Latin letters. TMDB gives a
     * French title ("L'Attaque des Titans") that Kitsu does not find, while the item also knows
     * "Attack on Titan" and "Shingeki no Kyojin".
     */
    private fun searchNames(media: Media): List<String> {
        val others = media.alternativeTitles
            .filter { name -> name.any(Char::isLetter) && name.filter(Char::isLetter).all { it.code < 0x250 } }
            .filterNot { MediaMerger.normalizeTitle(it) == MediaMerger.normalizeTitle(media.title) }
            .distinctBy(MediaMerger::normalizeTitle)
            .take(MAX_OTHER_NAME_SEARCHES)
        return listOf(media.title) + others
    }

    /**
     * Reference of [media] in a source that was not attached to it when it was listed (an anime opened from
     * a TMDB or Kitsu row). Title matching on the details page stops after [ENRICH_GRACE_MILLIS], which a
     * slow source such as Anime-Sama does not meet on a cold cache, so the source looks the title up here
     * instead, with the whole time of the stream search. A source that cannot search finds nothing.
     */
    private suspend fun refFoundByTitle(provider: MediaProvider, media: Media): ProviderRef? {
        if (ProviderCapability.SEARCH !in provider.info.capabilities) return null
        return lookUpRef(provider, media).await()
    }

    /**
     * The lookup of [media] in [provider], started once and kept: it runs in [backgroundScope], so leaving the
     * screen does not stop it, and the player that asks later waits for the same answer. A lookup that found
     * nothing is forgotten, so that opening the item again tries again.
     */
    private fun lookUpRef(provider: MediaProvider, media: Media): Deferred<ProviderRef?> {
        val key = "${provider.info.id}|${media.id}"
        return synchronized(refLookups) {
            refLookups[key]?.let { return@synchronized it }
            lateinit var lookup: Deferred<ProviderRef?>
            lookup = backgroundScope.async(start = CoroutineStart.LAZY) {
                val ref = withTimeoutOrNull(STREAM_TIMEOUT_MILLIS) { findByTitle(provider, media, tryOtherNames = true) }
                    ?.refFor(provider.info.id)
                if (ref == null) {
                    synchronized(refLookups) {
                        if (refLookups[key] === lookup) refLookups.remove(key)
                    }
                }
                ref
            }
            refLookups[key] = lookup
            lookup.start()
            lookup
        }
    }

    /**
     * Starts, as soon as the details of [media] are known, the lookup in the slow sources (those that ask for a
     * longer timeout, such as Anime-Sama) that are not attached to it yet. It takes tens of seconds on a cold
     * cache, so it runs while the user chooses an episode instead of after.
     */
    private fun prefetchRefs(media: Media) {
        enabled(ProviderCapability.STREAMS, setOf(media.type))
            .filter { provider ->
                ProviderCapability.SEARCH in provider.info.capabilities &&
                    provider.info.timeoutMillis != null &&
                    media.refFor(provider.info.id) == null
            }
            .forEach { provider -> lookUpRef(provider, media) }
    }

    /** Episodes of [season], from the provider that owns it. */
    suspend fun episodes(media: Media, season: Season): ProviderResult<List<Episode>> =
        withContext(workContext) { loadEpisodes(media, season) }

    private suspend fun loadEpisodes(media: Media, season: Season): ProviderResult<List<Episode>> {
        val providerId = season.providerId ?: return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.season_without_source)))
        val provider = provider(providerId) ?: return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.unknown_source)))
        if (!settings.isEnabled(provider.info)) {
            return ProviderResult.Failure(ProviderError.NotConfigured(AppStrings.get(Texts.source_disabled, provider.info.displayName)))
        }
        val ref = media.refFor(providerId) ?: return ProviderResult.Failure(ProviderError.NotFound())
        return call(provider) { episodes(ref, season) }
    }

    // ---------------------------------------------------------------- streams

    /** Playable sources from every enabled STREAMS provider, emitted progressively. */
    fun streams(media: Media, season: Season? = null, episode: Episode? = null): Flow<StreamProgress> = channelFlow<StreamProgress> {
        val active = enabled(ProviderCapability.STREAMS, setOf(media.type))
        if (active.isEmpty()) {
            send(StreamProgress(emptyList(), emptySet(), emptyMap(), done = true))
            return@channelFlow
        }
        val lock = Mutex()
        val sources = mutableListOf<StreamSource>()
        val pending = active.map { it.info.id }.toMutableSet()
        val failures = mutableMapOf<String, ProviderError>()
        send(StreamProgress(emptyList(), pending.toSet(), emptyMap(), done = false))
        coroutineScope {
            active.forEach { provider ->
                launch {
                    val ref = media.refFor(provider.info.id) ?: refFoundByTitle(provider, media)
                    val request = StreamRequest(media, ref, season, episode)
                    val result = call(provider, STREAM_TIMEOUT_MILLIS) { streams(request) }
                    val progress = lock.withLock {
                        pending.remove(provider.info.id)
                        when (result) {
                            is ProviderResult.Success -> sources += result.value
                            is ProviderResult.Failure -> failures[provider.info.id] = result.error
                            ProviderResult.Unsupported -> Unit
                        }
                        StreamProgress(sources.toList(), pending.toSet(), failures.toMap(), done = pending.isEmpty())
                    }
                    send(progress)
                }
            }
        }
    }.flowOn(workContext)

    /** Final, playable form of [source] (resolves short-lived URLs right before playback). */
    suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
        if (!source.isPlayable) {
            return ProviderResult.Failure(
                ProviderError.NotConfigured(source.unavailabilityReason ?: AppStrings.get(Texts.source_unavailable)),
            )
        }
        if (source.manualVerification != null) {
            return ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_required)))
        }
        if (source.resolverKey == null) return ProviderResult.Success(source)
        val provider = provider(source.providerId) ?: return ProviderResult.Failure(ProviderError.NotFound())
        val resolver = provider as? ResolvableStreams ?: return ProviderResult.Success(source)
        return when (val result = call(provider, STREAM_TIMEOUT_MILLIS) { resolver.resolve(source) }) {
            is ProviderResult.Success -> ProviderResult.Success(result.value.copy(unresolved = source))
            else -> result
        }
    }

    /** [source] ready to be shown to the viewer for its check. */
    suspend fun prepareVerification(source: StreamSource): ProviderResult<StreamSource> {
        val provider = provider(source.providerId) ?: return ProviderResult.Failure(ProviderError.NotFound())
        val verifier = provider as? HumanVerifiedStreams ?: return ProviderResult.Unsupported
        return withContext(workContext) { call(provider, STREAM_TIMEOUT_MILLIS) { verifier.prepareVerification(source) } }
    }

    /** The playable form of [source], once the viewer has passed its check. */
    suspend fun resolveAfterVerification(
        source: StreamSource,
        verificationToken: String,
    ): ProviderResult<StreamSource> {
        if (!source.isPlayable || source.manualVerification == null || verificationToken.isBlank()) {
            return ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_required)))
        }
        val provider = provider(source.providerId) ?: return ProviderResult.Failure(ProviderError.NotFound())
        val resolver = provider as? HumanVerifiedStreams
            ?: return ProviderResult.Failure(ProviderError.Unknown())
        return when (
            val result = call(provider, STREAM_TIMEOUT_MILLIS) {
                resolver.resolveAfterVerification(source, verificationToken)
            }
        ) {
            // No way back to [source]: renewing the link would need another check, which only the viewer can
            // pass. The link obtained is played as it is, and played again as it is when it is returned to.
            is ProviderResult.Success -> ProviderResult.Success(
                result.value.copy(resolverKey = null, manualVerification = null, unresolved = null),
            )
            else -> result
        }
    }

    /** A new link for [source], already resolved once; null when its provider has no way to give one. */
    suspend fun renew(source: StreamSource): ProviderResult<StreamSource>? = source.unresolved?.let { resolve(it) }

    suspend fun clearCache() = cache.clear()

    // ---------------------------------------------------------------- plumbing

    private suspend fun <T> call(
        provider: MediaProvider,
        timeout: Long = timeoutMillis,
        label: String = "call",
        block: suspend MediaProvider.() -> ProviderResult<T>,
    ): ProviderResult<T> {
        val startedAt = System.nanoTime()
        try {
            // A provider may need more time than the default (rate-limited sources); never less.
            return withTimeout(maxOf(timeout, provider.info.timeoutMillis ?: 0L)) { provider.block() }
        } catch (timeout: TimeoutCancellationException) {
            return ProviderResult.Failure(ProviderError.Timeout())
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            // A provider broke its contract by throwing; contain it so other providers keep working.
            return ProviderResult.Failure(ProviderError.Unknown(error.message ?: error::class.java.simpleName))
        } finally {
            onTiming(label, provider.info.id, (System.nanoTime() - startedAt) / 1_000_000)
        }
    }

    /**
     * Runs [block] for every provider in parallel and returns one result per provider. As soon as one
     * result is [isUseful], the others have [graceMillis] left; a provider still running after that is
     * cancelled and reported as a timeout, so one slow source never holds the others back.
     */
    private suspend fun <T> awaitWithGrace(
        caller: Job?,
        providers: List<MediaProvider>,
        graceMillis: Long,
        isUseful: (ProviderResult<T>) -> Boolean,
        block: suspend (MediaProvider) -> ProviderResult<T>,
    ): List<Pair<String, ProviderResult<T>>> {
        // Detached, not a child scope: a source stuck in a blocking call must not hold the return.
        val scope = detachedScope(caller)
        try {
        val answers = Channel<Pair<String, ProviderResult<T>>>(Channel.UNLIMITED)
        providers.forEach { provider -> scope.launch { answers.send(provider.info.id to block(provider)) } }
        val received = mutableListOf<Pair<String, ProviderResult<T>>>()
        var useful = false
        while (received.size < providers.size && !useful) {
            received += answers.receive()
            useful = isUseful(received.last().second)
        }
        if (received.size < providers.size) {
            withTimeoutOrNull(graceMillis) {
                while (received.size < providers.size) received += answers.receive()
            }
        }
        val missing = providers.map { it.info.id } - received.map { it.first }.toSet()
        // Keep the provider order, which decides how rows are interleaved and merged.
        val byId = received.toMap() + missing.associateWith { ProviderResult.Failure(ProviderError.Timeout()) }
        return providers.map { it.info.id to byId.getValue(it.info.id) }
        } finally {
            scope.cancel()
        }
    }

    /**
     * A scope on the current dispatcher, cancelled with [caller] but not awaited by the request: [caller] is
     * the job from before the switch to [workContext], whose block would otherwise wait for this scope.
     */
    private suspend fun detachedScope(caller: Job?): CoroutineScope =
        CoroutineScope(currentCoroutineContext() + SupervisorJob(caller))

    private suspend fun readCachedList(key: String): List<Media>? =
        cache.get(key)?.let { payload -> runCatching { json.decodeFromString(mediaListSerializer, payload) }.getOrNull() }

    private suspend fun writeCachedList(key: String, value: List<Media>, ttl: Long) {
        runCatching { json.encodeToString(mediaListSerializer, value) }.getOrNull()?.let { cache.put(key, it, ttl) }
    }

    private fun activeCacheIdentity(active: List<MediaProvider>): String {
        val identity = active.sortedBy { it.info.id }.joinToString("|") { provider ->
            val fields = provider.info.configFields.sortedBy { it.key }.joinToString(",") { field ->
                "${field.key}=${settings.configValue(provider.info.id, field.key).orEmpty()}"
            }
            "${provider.info.id}{$fields}"
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }.take(16)
    }

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS = 15_000L
        /** Some sources rate-limit and need several sequential requests to list streams. */
        const val STREAM_TIMEOUT_MILLIS = 45_000L
        const val MIN_QUERY_LENGTH = 2
        const val MAX_ROW_ITEMS = 40
        const val SEARCH_TTL = 30 * 60_000L
        const val CATALOG_TTL = 6 * 60 * 60_000L
        /** A row missing a slow source is kept briefly: instant next time, retried soon. */
        const val PARTIAL_CATALOG_TTL = 10 * 60_000L
        /** Time the other sources get once one source has delivered a row. */
        const val CATALOG_GRACE_MILLIS = 2_500L
        /** Time title matching (cast, backdrop, ratings) gets once the item's own sources have answered. */
        const val ENRICH_GRACE_MILLIS = 3_000L
        /** Other names a source is asked for, after the title, when it does not know the item by its title. */
        const val MAX_OTHER_NAME_SEARCHES = 2
    }
}

data class ProviderStatus(
    val info: ProviderInfo,
    val enabled: Boolean,
    val configValues: Map<String, String?>,
)

data class SearchProgress(
    val query: String,
    val results: List<Media>,
    val pendingProviders: Set<String>,
    val failures: Map<String, ProviderError>,
    val done: Boolean,
    val noProviders: Boolean = false,
)

data class CatalogResult(
    val section: CatalogSection,
    val items: List<Media>,
    val failures: Map<String, ProviderError>,
    val fromCache: Boolean = false,
)

data class StreamProgress(
    val sources: List<StreamSource>,
    val pendingProviders: Set<String>,
    val failures: Map<String, ProviderError>,
    val done: Boolean,
)
