package com.darkflix.tv.provider

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.security.MessageDigest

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
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
) {
    init {
        val duplicates = providers.groupBy { it.info.id }.filterValues { it.size > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate provider ids: $duplicates" }
    }

    private val merger = MediaMerger(priorityOf = { id -> provider(id)?.info?.metadataPriority ?: 0 })
    private val mediaListSerializer = ListSerializer(Media.serializer())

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
                settings.isEnabled(info)
        }

    // ---------------------------------------------------------------- search

    /**
     * Global search across every enabled SEARCH provider. Emits a new [SearchProgress] each time a
     * provider answers; the last emission has [SearchProgress.done] = true.
     */
    fun search(query: String, types: Set<MediaType> = MediaType.entries.toSet()): Flow<SearchProgress> = channelFlow {
        val trimmed = query.trim()
        val active = enabled(ProviderCapability.SEARCH, types)
        if (trimmed.length < MIN_QUERY_LENGTH || active.isEmpty()) {
            send(SearchProgress(trimmed, emptyList(), emptySet(), emptyMap(), done = true, noProviders = active.isEmpty()))
            return@channelFlow
        }
        val cacheKey = "search:v3:${types.sorted().joinToString(",")}:${active.joinToString(",") { it.info.id }}:" +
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
    }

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
        val active = enabled(ProviderCapability.CATALOG)
        if (active.isEmpty()) return CatalogResult(section, emptyList(), emptyMap())
        val cacheKey = "catalog:v3:${section.name}:${active.joinToString(",") { it.info.id }}:" +
            activeCacheIdentity(active)
        if (!forceRefresh) {
            readCachedList(cacheKey)?.let { return CatalogResult(section, it, emptyMap(), fromCache = true) }
        }
        val results = coroutineScope {
            active.map { provider -> async { provider.info.id to call(provider) { catalog(section) } } }.awaitAll()
        }
        val failures = results.mapNotNull { (id, r) -> (r as? ProviderResult.Failure)?.let { id to it.error } }.toMap()
        // Interleave providers so one large catalogue does not push the others off the row.
        val lists = results.mapNotNull { (_, r) -> r.getOrNull() }
        val interleaved = buildList {
            val maxSize = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until maxSize) lists.forEach { list -> list.getOrNull(i)?.let(::add) }
        }
        val merged = merger.merge(interleaved).take(MAX_ROW_ITEMS)
        if (merged.isNotEmpty()) writeCachedList(cacheKey, merged, CATALOG_TTL)
        return CatalogResult(section, merged, failures)
    }

    // ---------------------------------------------------------------- details

    /**
     * Full details: asks every enabled provider that knows [media], then, when [enrich] is true, lets
     * METADATA providers that do not know it yet match it by title (adds cast, backdrop, ratings).
     * The returned item keeps `media.id`, so navigation and the library stay stable.
     */
    suspend fun details(media: Media, enrich: Boolean = true): ProviderResult<Media> = coroutineScope {
        val known = media.sources.mapNotNull { ref ->
            provider(ref.providerId)?.takeIf { settings.isEnabled(it.info) }?.let { it to ref }
        }
        val detailCalls = known.map { (provider, ref) -> async { call(provider) { details(ref) } } }
        val enrichCalls = if (enrich) {
            enabled(ProviderCapability.METADATA, setOf(media.type))
                .filter { candidate -> known.none { it.first.info.id == candidate.info.id } }
                .map { provider -> async { matchByTitle(provider, media) } }
        } else {
            emptyList()
        }
        val detailResults = detailCalls.awaitAll()
        val found = detailResults.mapNotNull { it.getOrNull() } + enrichCalls.awaitAll().filterNotNull()
        if (found.isEmpty()) {
            val firstError = detailResults.firstNotNullOfOrNull { (it as? ProviderResult.Failure)?.error }
            return@coroutineScope if (firstError != null && known.isNotEmpty()) {
                ProviderResult.Failure(firstError)
            } else {
                ProviderResult.Success(media)
            }
        }
        val combined = merger.combine(listOf(media) + found)
        ProviderResult.Success(combined.copy(id = media.id))
    }

    private suspend fun matchByTitle(provider: MediaProvider, media: Media): Media? {
        val candidates = call(provider) { search(media.title, setOf(media.type)) }.getOrNull().orEmpty()
        val match = candidates.firstOrNull { merger.merge(listOf(media, it)).size == 1 } ?: return null
        val ref = match.refFor(provider.info.id) ?: return match
        return call(provider) { details(ref) }.getOrNull() ?: match
    }

    /** Episodes of [season], from the provider that owns it. */
    suspend fun episodes(media: Media, season: Season): ProviderResult<List<Episode>> {
        val providerId = season.providerId ?: return ProviderResult.Failure(ProviderError.NotFound("Saison sans source."))
        val provider = provider(providerId) ?: return ProviderResult.Failure(ProviderError.NotFound("Source inconnue."))
        if (!settings.isEnabled(provider.info)) {
            return ProviderResult.Failure(ProviderError.NotConfigured("La source ${provider.info.displayName} est désactivée."))
        }
        val ref = media.refFor(providerId) ?: return ProviderResult.Failure(ProviderError.NotFound())
        return call(provider) { episodes(ref, season) }
    }

    // ---------------------------------------------------------------- streams

    /** Playable sources from every enabled STREAMS provider, emitted progressively. */
    fun streams(media: Media, season: Season? = null, episode: Episode? = null): Flow<StreamProgress> = channelFlow {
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
                    val request = StreamRequest(media, media.refFor(provider.info.id), season, episode)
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
    }

    /** Final, playable form of [source] (resolves short-lived URLs right before playback). */
    suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
        if (!source.isPlayable) {
            return ProviderResult.Failure(
                ProviderError.NotConfigured(source.unavailabilityReason ?: "Cette source est indisponible."),
            )
        }
        if (source.resolverKey == null) return ProviderResult.Success(source)
        val provider = provider(source.providerId) ?: return ProviderResult.Failure(ProviderError.NotFound())
        val resolver = provider as? ResolvableStreams ?: return ProviderResult.Success(source)
        return call(provider, STREAM_TIMEOUT_MILLIS) { resolver.resolve(source) }
    }

    suspend fun clearCache() = cache.clear()

    // ---------------------------------------------------------------- plumbing

    private suspend fun <T> call(
        provider: MediaProvider,
        timeout: Long = timeoutMillis,
        block: suspend MediaProvider.() -> ProviderResult<T>,
    ): ProviderResult<T> = try {
        // A provider may need more time than the default (rate-limited sources); never less.
        withTimeout(maxOf(timeout, provider.info.timeoutMillis ?: 0L)) { provider.block() }
    } catch (timeout: TimeoutCancellationException) {
        ProviderResult.Failure(ProviderError.Timeout())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        // A provider broke its contract by throwing; contain it so other providers keep working.
        ProviderResult.Failure(ProviderError.Unknown(error.message ?: error::class.java.simpleName))
    }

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
