package com.darkflix.tv.providers.movix

import com.darkflix.tv.playback.VidzyToken
import com.darkflix.tv.core.AppLog
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.tmdbEpisodeOf
import com.darkflix.tv.domain.model.tmdbSeasonOf
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.HumanVerifiedStreams
import com.darkflix.tv.provider.ManualSourceVerification
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

enum class MovixCatalog(val displayName: String) {
    PURSTREAM("Bravo"),
    FSTREAM("FStream"),
    WIFLIX("Lynx"),
    CPASMAL("Cpasmal"),
    VOIRDRAMA("Voirdrama"),
    LINKS("Community"),
    FRENCH_STREAM("FrenchStream"),
    KISSKH("KissKH"),
    VODIX("Vodix"),
    MULTI("Multi"),
    SWIFTFLOW("SwiftFlow"),
    IBDOV("Ibdov"),
}

data class MovixCatalogRoute(
    val catalog: MovixCatalog,
    val sources: List<StreamSource>,
    val unavailableReason: String? = null,
) {
    val available: Boolean get() = unavailableReason == null && sources.isNotEmpty()
}

class MovixProvider internal constructor(
    private val context: ProviderContext,
    private val api: MovixApi,
) : MediaProvider, ResolvableStreams, HumanVerifiedStreams {
    constructor(context: ProviderContext) : this(context, MovixApi(context))

    override val info = ProviderInfo(
        id = PROVIDER_ID,
        displayName = "Movix",
        capabilities = setOf(ProviderCapability.STREAMS),
        // ANIME for anime films only: Movix's film catalogue has them (Spirited Away, Your Name...). For an
        // anime episode its site uses Anime-Sama's players, which the Anime-Sama provider already lists, and
        // its series catalogues answer nothing; see [streams].
        supportedTypes = setOf(
            MediaType.MOVIE,
            MediaType.SERIES,
            MediaType.ANIME,
            MediaType.CARTOON,
            MediaType.DOCUMENTARY,
        ),
        enabledByDefault = true,
        timeoutMillis = 35_000L,
        description = "Lecteurs français VF/VOSTFR issus des catalogues publics Movix.",
        descriptionKey = Texts.provider_movix_description,
        configFields = listOf(
            ProviderConfigField(PORTAL_KEY, "Portail Movix", hint = "URL HTTPS du portail officiel"),
            ProviderConfigField(API_KEY, "API Movix", hint = "Optionnel: origine API explicite"),
        ),
    )

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
        val media = request.media
        val isAnime = media.type == MediaType.ANIME
        // An anime episode is left to Anime-Sama at once, with no request and no error.
        if (isAnime && !media.isFilm) return ProviderResult.Success(emptyList())
        val tmdbId = knownTmdbId(media)
            ?: return if (isAnime) ProviderResult.Success(emptyList())
            else ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.movix_no_tmdb_id)))
        val isMovie = media.isFilm || media.type == MediaType.MOVIE
        val season = request.season
        val episode = request.episode
        if (!isMovie && (season == null || episode == null)) {
            return ProviderResult.Success(emptyList())
        }
        // Movix numbers seasons and episodes as TMDB does; a season with TMDB episode ranges is mapped onto them.
        val seasonNumber = season.tmdbSeasonOf(episode?.number)
        val episodeNumber = season.tmdbEpisodeOf(episode?.number)
        if (!isMovie && (seasonNumber == null || episodeNumber == null)) {
            return ProviderResult.Success(emptyList())
        }

        return try {
            withContext(Dispatchers.IO) {
                api.streams(
                    tmdbId = tmdbId,
                    imdbId = knownImdbId(media),
                    isMovie = isMovie,
                    season = seasonNumber,
                    episode = episodeNumber,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ProviderResult.Failure(ProviderError.Network())
        }
    }

    override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
        if (source.manualVerification != null) {
            return ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_required)))
        }
        return api.resolve(source)
    }

    override suspend fun prepareVerification(source: StreamSource): ProviderResult<StreamSource> =
        api.prepareVerification(source)

    override suspend fun resolveAfterVerification(
        source: StreamSource,
        verificationToken: String,
    ): ProviderResult<StreamSource> = api.resolveAfterVerification(source, verificationToken)

    private fun knownTmdbId(media: Media): Long? = sequenceOf(
        media.externalIds.tmdbId,
        media.id.takeIf { it.startsWith("tmdb:") }?.substringAfterLast(':'),
        media.sources.firstOrNull { it.providerId == "tmdb" }?.itemId?.substringAfterLast(':'),
    ).mapNotNull { it?.toLongOrNull()?.takeIf { id -> id > 0 } }.firstOrNull()

    private fun knownImdbId(media: Media): String? = sequenceOf(
        media.externalIds.imdbId,
        media.id.takeIf { it.startsWith("imdb:") }?.substringAfter(':'),
    ).mapNotNull { it?.takeIf(Regex("""tt\d+""")::matches) }.firstOrNull()

    companion object {
        const val PROVIDER_ID = "movix"
        const val PORTAL_KEY = "portal"
        const val API_KEY = "api"
        const val DEFAULT_PORTAL = "https://movix.ninja"
        const val DEFAULT_API = "https://api.movix.ninja"
    }
}

class MovixApi internal constructor(
    private val context: ProviderContext,
    private val testApiBaseResolver: (suspend () -> String?)? = null,
    private val testApiBasesResolver: (suspend () -> List<String>)? = null,
) {
    private val httpClient = context.httpClient.newBuilder().apply {
        if (testApiBaseResolver == null && testApiBasesResolver == null) {
            dns(SafeDns(MovixDns()))
        }
    }.build()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }

    @Volatile
    private var apiBase: String? = null

    @Volatile
    private var apiBases: List<String> = emptyList()

    private val apiBaseLock = Any()

    internal data class CatalogStats(
        val successfulCalls: java.util.concurrent.atomic.AtomicInteger =
            java.util.concurrent.atomic.AtomicInteger(),
        val networkFailures: java.util.concurrent.atomic.AtomicInteger =
            java.util.concurrent.atomic.AtomicInteger(),
        val plannedCalls: java.util.concurrent.atomic.AtomicInteger =
            java.util.concurrent.atomic.AtomicInteger(),
        val httpFailures: MutableList<Int> = CopyOnWriteArrayList(),
        val parsingFailureCount: java.util.concurrent.atomic.AtomicInteger =
            java.util.concurrent.atomic.AtomicInteger(),
    ) {
        @Synchronized
        fun success() { successfulCalls.incrementAndGet() }

        @Synchronized
        fun networkFailure() { networkFailures.incrementAndGet() }

        @Synchronized
        fun httpFailure(code: Int) { httpFailures += code }

        @Synchronized
        fun parsingFailure() { parsingFailureCount.incrementAndGet() }

        @Synchronized
        fun snapshot(): CatalogStats =
            CatalogStats(
                java.util.concurrent.atomic.AtomicInteger(successfulCalls.get()),
                java.util.concurrent.atomic.AtomicInteger(networkFailures.get()),
                java.util.concurrent.atomic.AtomicInteger(plannedCalls.get()),
                CopyOnWriteArrayList(httpFailures),
                parsingFailureCount,
            )
    }

    suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
        val embedUrl = source.resolverKey ?: return ProviderResult.Success(source)
        val uri = runCatching { URI(embedUrl) }.getOrNull()
            ?: return ProviderResult.Failure(ProviderError.NotFound("Lien Vidzy invalide."))
        val embedOrigin = "${uri.scheme}://${uri.host}"
        val page = execute(
            Request.Builder()
                .url(embedUrl)
                .header("Accept", "text/html")
                .header("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
                .header("Referer", "https://movix.ninja/")
                .header("User-Agent", VIDZY_USER_AGENT)
                .build(),
        )?.second ?: run {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "page fetch failed host=${uri.host}")
            return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.movix_vidzy_player_unavailable)))
        }
        val directUrl = extractVidzyHls(page) ?: run {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "no m3u8 in page len=${page.length}")
            return ProviderResult.Failure(
                ProviderError.NotFound(AppStrings.get(Texts.movix_vidzy_not_found)),
            )
        }
        if (!isReachable(directUrl, referer = embedUrl, origin = embedOrigin)) {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "not reachable m3u8 host=${URI(directUrl).host}")
            return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.movix_vidzy_refused)))
        }
        // The playlists can answer while the segment server is dead: the player would then sit on "loading".
        if (!firstSegmentResponds(directUrl, referer = embedUrl, origin = embedOrigin)) {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "first segment dead host=${URI(directUrl).host}")
            return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.movix_vidzy_unavailable)))
        }
        return ProviderResult.Success(
            source.copy(
                url = directUrl,
                kind = StreamKind.HLS,
                qualityLabel = source.qualityLabel ?: "Auto",
                headers = mapOf(
                    "Referer" to embedUrl,
                    "Origin" to embedOrigin,
                    // The client the link was given to, and checked with, is the one that plays it.
                    "User-Agent" to VIDZY_USER_AGENT,
                ),
                resolverKey = null,
                navigationAllowedHosts = emptySet(),
            ),
        )
    }

    internal fun extractVidzyHls(page: String): String? {
        val normalized = page
            .replace("""\/""", "/")
            .replace("\\u002F", "/")
            .replace("&amp;", "&")
        val candidate = Regex(
            """https://[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?""",
            RegexOption.IGNORE_CASE,
        ).find(normalized)?.value
            ?: Regex("""//[^\s"'<>]+\.m3u8(?:\?[^\s"'<>]*)?""", RegexOption.IGNORE_CASE)
                .find(normalized)?.value?.let { "https:$it" }
            ?: return null
        return candidate.takeIf {
            val uri = runCatching { URI(it) }.getOrNull()
            uri != null && uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
        }
    }

    suspend fun streams(
        tmdbId: Long,
        imdbId: String?,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
    ): ProviderResult<List<StreamSource>> = coroutineScope {
        val base = resolveApiBase()
            ?: return@coroutineScope ProviderResult.Failure(
                ProviderError.Network(AppStrings.get(Texts.movix_unreachable)),
            )
        val stats = CatalogStats()
        val routeCatalogs = if (isMovie) {
            listOf(
                MovixCatalog.PURSTREAM,
                MovixCatalog.FSTREAM,
                MovixCatalog.WIFLIX,
                MovixCatalog.CPASMAL,
                MovixCatalog.LINKS,
                MovixCatalog.KISSKH,
                MovixCatalog.VODIX,
                MovixCatalog.MULTI,
                MovixCatalog.SWIFTFLOW,
                MovixCatalog.IBDOV,
            ) + if (imdbId != null) listOf(MovixCatalog.FRENCH_STREAM) else emptyList()
        } else if (season != null && episode != null) {
            listOf(
                MovixCatalog.PURSTREAM,
                MovixCatalog.FSTREAM,
                MovixCatalog.WIFLIX,
                MovixCatalog.CPASMAL,
                MovixCatalog.VOIRDRAMA,
                MovixCatalog.LINKS,
                MovixCatalog.KISSKH,
                MovixCatalog.VODIX,
                MovixCatalog.MULTI,
                MovixCatalog.SWIFTFLOW,
            ) + if (imdbId != null) listOf(MovixCatalog.FRENCH_STREAM) else emptyList()
        } else {
            emptyList()
        }
        stats.plannedCalls.set(routeCatalogs.size)
        val found = routes(
            base = base,
            tmdbId = tmdbId,
            imdbId = imdbId,
            isMovie = isMovie,
            season = season,
            episode = episode,
            stats = stats,
            catalogs = routeCatalogs,
        ).flatMap { it.sources }.distinctBy {
            // These files have no address of their own yet: they all carry the portal's.
            if (it.resolverKey?.startsWith("$SWIFTFLUX_PREFIX|") == true) it.id else "${it.url}|${it.language.orEmpty()}"
        }
        val finalStats = stats.snapshot()
        if (found.isNotEmpty() || finalStats.successfulCalls.get() > 0) {
            ProviderResult.Success(found)
        } else {
            val non404Http = finalStats.httpFailures.filter { it != 404 }.distinct()
            val completedCalls =
                finalStats.httpFailures.size +
                    finalStats.networkFailures.get() +
                    finalStats.parsingFailureCount.get() +
                    finalStats.successfulCalls.get()
            val allCalls404 =
                finalStats.plannedCalls.get() > 0 &&
                    completedCalls == finalStats.plannedCalls.get() &&
                    finalStats.httpFailures.isNotEmpty() &&
                    finalStats.httpFailures.all { it == 404 } &&
                    finalStats.networkFailures.get() == 0 &&
                    finalStats.parsingFailureCount.get() == 0
            when {
                non404Http.isNotEmpty() -> ProviderResult.Failure(ProviderError.Http(non404Http.minOrNull() ?: 0))
                finalStats.parsingFailureCount.get() > 0 -> ProviderResult.Failure(ProviderError.Parsing())
                finalStats.networkFailures.get() > 0 ->
                    ProviderResult.Failure(ProviderError.Network(AppStrings.get(Texts.movix_unreachable)))
                allCalls404 -> ProviderResult.Failure(
                    ProviderError.NotFound(AppStrings.get(Texts.movix_no_source)),
                )
                else -> ProviderResult.Failure(ProviderError.Network(AppStrings.get(Texts.movix_unreachable)))
            }
        }
    }

    internal suspend fun routes(
        base: String,
        tmdbId: Long,
        imdbId: String?,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
        catalogs: List<MovixCatalog>,
    ): List<MovixCatalogRoute> = coroutineScope {
        catalogs.map { catalog ->
            async {
                val sources = when (catalog) {
                    MovixCatalog.PURSTREAM ->
                        purstream(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.FSTREAM ->
                        fstream(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.WIFLIX ->
                        wiflix(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.CPASMAL ->
                        cpasmal(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.VOIRDRAMA ->
                        if (isMovie || season == null || episode == null) emptyList()
                        else voirdrama(base, tmdbId, season, episode, stats)
                    MovixCatalog.LINKS ->
                        links(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.FRENCH_STREAM ->
                        if (imdbId == null) emptyList()
                        else frenchStream(base, imdbId, isMovie, season, episode, stats)
                    MovixCatalog.KISSKH -> kisskh(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.VODIX -> vodix(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.MULTI -> multi(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.SWIFTFLOW -> swiftFlow(base, tmdbId, isMovie, season, episode, stats)
                    MovixCatalog.IBDOV ->
                        if (isMovie) ibdov(base, tmdbId, stats) else emptyList()
                }
                MovixCatalogRoute(
                    catalog = catalog,
                    sources = sources,
                    unavailableReason = if (sources.isEmpty()) AppStrings.get(Texts.movix_catalogue_silent) else null,
                )
            }
        }.awaitAll()
    }

    private suspend fun resolveApiBase(): String? {
        apiBase?.let { return it }
        testApiBasesResolver?.invoke()?.takeIf { it.isNotEmpty() }?.let { bases ->
            return setApiBases(bases)
        }
        testApiBaseResolver?.invoke()?.trimEnd('/')?.let { base ->
            return setApiBases(listOf(base))
        }
        context.config(MovixProvider.PROVIDER_ID, MovixProvider.API_KEY)
            ?.trim()?.takeIf { it.isNotEmpty() }?.let(::normalizeHttpsOrigin)?.let {
                return setApiBases(listOf(it))
            }

        val portal = context.config(MovixProvider.PROVIDER_ID, MovixProvider.PORTAL_KEY)
            ?.trim()?.takeIf { it.isNotEmpty() }?.let(::normalizeHttpsOrigin)
            ?: MovixProvider.DEFAULT_PORTAL
        if (portal == MovixProvider.DEFAULT_PORTAL) {
            val candidates = defaultApiBases()
            return setApiBases(candidates)
        }

        val portalPage = execute(Request.Builder().url(portal).header("Accept", "text/html").build())?.second
            ?: return null
        Regex("""https://api\.[a-z0-9.-]*movix[a-z0-9.-]+""", RegexOption.IGNORE_CASE)
            .find(portalPage)?.value?.trimEnd('/')?.let {
            return setApiBases(listOf(it))
            }

        val origins = buildList {
            add(portal)
            Regex("""href=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).findAll(portalPage).forEach {
                normalizeHttpsOrigin(it.groupValues[1])?.let(::add)
            }
            Regex("""(?:[a-z0-9-]+\.)*movix\.[a-z]{2,12}""", RegexOption.IGNORE_CASE).findAll(portalPage).forEach {
                add("https://${it.value}")
            }
        }.distinct().take(6)

        for (origin in origins) {
            val html = execute(Request.Builder().url(origin).header("Accept", "text/html").build())?.second ?: continue
            val assets = Regex("""(?:src|href)=["']([^"']*/assets/[^"']+\.js)["']""", RegexOption.IGNORE_CASE)
                .findAll(html).map { it.groupValues[1] }.take(12).mapNotNull { asset ->
                    // Relative, root-relative and protocol-relative paths all resolve against the portal; only https is kept.
                    origin.toHttpUrlOrNull()?.resolve(asset)?.takeIf { it.isHttps }?.toString()
                }.distinct()
            for (asset in assets) {
                val bundle = execute(Request.Builder().url(asset).header("Accept", "application/javascript").build())?.second
                    ?: continue
                Regex("""https://api\.[a-z0-9.-]*movix[a-z0-9.-]+""", RegexOption.IGNORE_CASE)
                    .find(bundle)?.value?.trimEnd('/')?.let {
                        return setApiBases(listOf(it))
                    }
            }
            val probe = execute(Request.Builder().url("$origin/api/tmdb/movie/603").header("Accept", "application/json").build())?.second
            if (probe?.contains("\"tmdb_details\"") == true) {
                return setApiBases(listOf(origin))
            }
        }
        return null
    }

    private suspend fun defaultApiBases(): List<String> {
        val configured = execute(
            Request.Builder()
                .url(MOVIX_ADDRESSES_URL)
                .header("Accept", "application/json")
                .build(),
        )?.second?.let(::apiBasesFromAddressJson).orEmpty()
        if (configured.isEmpty()) {
            AppLog.warn(TAG, "Movix active API list unavailable; using built-in mirrors")
        } else {
            AppLog.info(TAG, "Loaded ${configured.size} active Movix API mirror(s)")
        }
        return (configured + FALLBACK_API_BASES).distinct()
    }

    internal fun apiBasesFromAddressJson(body: String): List<String> {
        val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return emptyList()
        val portalUrls = buildList {
            (root["primary"] as? JsonObject)?.string("url")?.let(::add)
            (root["active"] as? JsonArray)?.forEach { entry ->
                (entry as? JsonObject)?.string("url")?.let(::add)
            }
        }
        return portalUrls.mapNotNull(::apiBaseFromPortalUrl).distinct()
    }

    private fun apiBaseFromPortalUrl(value: String): String? {
        val uri = runCatching { URI(value) }.getOrNull() ?: return null
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val tld = host.removePrefix("movix.")
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            uri.userInfo != null ||
            (uri.port != -1 && uri.port != 443) ||
            !host.startsWith("movix.") ||
            !Regex("[a-z]{2,12}").matches(tld)
        ) return null
        return "https://api.$host"
    }

    private fun setApiBases(bases: List<String>, selected: String = bases.first()): String =
        synchronized(apiBaseLock) {
            apiBases = bases
            apiBase = selected
            AppLog.info(TAG, "Using Movix API host=${URI(selected).host}")
            selected
        }

    private fun refreshApiBase(failedBase: String): String? = synchronized(apiBaseLock) {
        val current = apiBase
        if (current != failedBase) return@synchronized current
        val next = apiBases.drop(apiBases.indexOf(failedBase).coerceAtLeast(0) + 1)
            .firstOrNull { it != failedBase }
        if (next == null) {
            // Every mirror failed: start again from the first one next time instead of staying on the last for good.
            apiBases.firstOrNull()?.let { apiBase = it }
            return@synchronized null
        }
        apiBase = next
        AppLog.info(TAG, "Retrying Movix API on host=${URI(next).host}")
        next
    }

    internal suspend fun isReachable(url: String, referer: String, origin: String? = null): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val loopbackTestScheme =
            testApiBaseResolver != null &&
                uri.scheme.equals("http", ignoreCase = true) &&
                uri.host?.isNotBlank() == true
        if (!loopbackTestScheme && !uri.scheme.equals("https", ignoreCase = true)) return false
        if (uri.host.isNullOrBlank()) return false
        val requestOrigin = origin ?: "${uri.scheme}://${uri.host}"
        val response = executeResponse(
            Request.Builder()
                .url(url)
                .header("Accept", "*/*")
                .header("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
                .header("Origin", requestOrigin)
                .header("Referer", referer)
                .header("User-Agent", VIDZY_USER_AGENT)
                .build(),
            readBody = false,
        )
        return response?.first?.let { it in 200..299 } == true
    }

    /**
     * Follows [url] (master, then first variant) down to its first media segment and asks for its first bytes
     * within [SEGMENT_TIMEOUT_MS]. True when a playlist has nothing to follow, so only a segment that never
     * answers, or a playlist that fails, rules a stream out.
     */
    internal suspend fun firstSegmentResponds(url: String, referer: String, origin: String): Boolean {
        val master = fetchPlaylist(url, referer, origin) ?: run {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "master body fetch failed after reachable check")
            return false
        }
        val first = firstPlaylistEntry(master) ?: return true
        var segment = resolveHttps(url, first)?.let { VidzyToken.carry(it, from = url) } ?: run {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "variant/segment URL unresolved")
            return false
        }
        if (master.contains("#EXT-X-STREAM-INF")) {
            val variantResponse = executeResponse(playlistRequest(segment, referer, origin))
            val variant = variantResponse?.takeIf { it.first in 200..299 }?.second ?: run {
                com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "variant playlist fetch failed code=${variantResponse?.first ?: -1} host=${URI(segment).host}")
                return false
            }
            val entry = firstPlaylistEntry(variant) ?: return true
            segment = resolveHttps(segment, entry)?.let { VidzyToken.carry(it, from = url) } ?: run {
                com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "segment URL unresolved")
                return false
            }
        }
        val client = httpClient.newBuilder().callTimeout(SEGMENT_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build()
        var code = executeResponse(
            playlistRequest(segment, referer, origin).newBuilder().header("Range", "bytes=0-1023").build(),
            readBody = false,
            client = client,
        )?.first ?: -1
        if (code == 416 || code == 403 || code == -1) {
            // Some CDNs refuse byte ranges or require a plain GET: retry once without Range.
            code = executeResponse(playlistRequest(segment, referer, origin), readBody = false, client = client)?.first ?: -1
        }
        if (code !in 200..299) {
            com.darkflix.tv.core.AppLog.warn("DarkFlixVidzy", "segment check failed code=$code host=${URI(segment).host}")
        }
        return code in 200..299
    }

    private suspend fun fetchPlaylist(url: String, referer: String, origin: String): String? =
        executeResponse(playlistRequest(url, referer, origin))
            ?.takeIf { (code, _) -> code in 200..299 }?.second

    private fun playlistRequest(url: String, referer: String, origin: String): Request =
        Request.Builder()
            .url(url)
            .header("Accept", "*/*")
            .header("Origin", origin)
            .header("Referer", referer)
            .header("User-Agent", VIDZY_USER_AGENT)
            .build()

    private fun firstPlaylistEntry(playlist: String): String? =
        playlist.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("#") }

    private fun resolveHttps(base: String, reference: String): String? {
        val resolved = runCatching { URI(base).resolve(reference.trim()) }.getOrNull() ?: return null
        return resolved.toString().takeIf {
            resolved.scheme.equals("https", ignoreCase = true) && !resolved.host.isNullOrBlank()
        }
    }

    private suspend fun fstream(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> =
        if (isMovie) {
            val payload = getJson(base, "/api/fstream/movie/$tmdbId", stats) ?: return emptyList()
            players("FStream", payload["players"])
        } else {
            val payload = getJson(base, "/api/fstream/tv/$tmdbId/season/$season", stats) ?: return emptyList()
            val node = payload.jsonObjectValue("episodes")?.get(episode.toString()) as? JsonObject
            players("FStream", node?.get("languages"), episode)
        }

    private suspend fun purstream(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val path = if (isMovie) {
            "/api/purstream/movie/$tmdbId/stream"
        } else {
            "/api/purstream/tv/$tmdbId/stream?season=$season&episode=$episode"
        }
        val payload = getJson(base, path, stats) ?: return emptyList()
        return payload.array("sources").mapNotNull { node ->
            val source = node as? JsonObject ?: return@mapNotNull null
            val name = source.string("name").orEmpty()
            val server = name.substringBefore('|').trim().takeIf { it.isNotEmpty() }
            toSource(
                "Bravo",
                source.string("url"),
                releaseQuality(name) ?: "Auto",
                languageFromName(name),
                server,
                source.string("format"),
            )
        }
    }

    private suspend fun ibdov(
        base: String,
        tmdbId: Long,
        stats: CatalogStats,
    ): List<StreamSource> {
        val payload = getJson(base, "/api/ibdov/movie/$tmdbId", stats) ?: return emptyList()
        if (!payload.boolean("success")) return emptyList()
        return players("Ibdov", payload["players"])
    }

    private suspend fun wiflix(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> =
        if (isMovie) {
            val payload = getJson(base, "/api/wiflix/movie/$tmdbId", stats) ?: return emptyList()
            players("Lynx", payload["players"])
        } else {
            val payload = getJson(base, "/api/wiflix/tv/$tmdbId/$season", stats) ?: return emptyList()
            val node = payload.jsonObjectValue("episodes")?.get(episode.toString()) as? JsonObject
            players("Lynx", node, episode)
        }

    private suspend fun cpasmal(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val path = if (isMovie) "/api/cpasmal/movie/$tmdbId"
        else "/api/cpasmal/tv/$tmdbId/$season/$episode"
        val payload = getJson(base, path, stats) ?: return emptyList()
        return payload.jsonObjectValue("links")?.entries?.flatMap { (language, links) ->
            links as? JsonArray ?: return@flatMap emptyList()
            links.mapNotNull { node ->
                val obj = node as? JsonObject ?: return@mapNotNull null
                toSource("Cpasmal", obj.string("url") ?: obj.string("link"), "Auto", language,
                    obj.string("server") ?: obj.string("name"))
            }
        }.orEmpty()
    }

    private suspend fun voirdrama(
        base: String,
        tmdbId: Long,
        season: Int,
        episode: Int,
        stats: CatalogStats,
    ): List<StreamSource> {
        val payload = getJson(base, "/api/drama/tv/$tmdbId?season=$season&episode=$episode", stats) ?: return emptyList()
        return payload.array("data").mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            toSource("Voirdrama", obj.string("link") ?: obj.string("url"), "Auto", "?", obj.string("name"))
        }
    }

    private suspend fun frenchStream(
        base: String,
        imdbId: String,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> =
        if (isMovie) {
            val payload = getJson(base, "/api/imdb/movie/$imdbId", stats) ?: return emptyList()
            payload.array("player_links").mapNotNull { node ->
                val obj = node as? JsonObject ?: return@mapNotNull null
                val quality = if (obj.boolean("is_hd")) "HD" else "Auto"
                toSource("FrenchStream", obj.string("link"), quality, "?", obj.string("player"))
            }
        } else {
            val payload = getJson(base, "/api/imdb/tv/$imdbId", stats) ?: return emptyList()
            payload.array("series").flatMap { seriesNode ->
                val series = seriesNode as? JsonObject ?: return@flatMap emptyList()
                series.array("seasons").flatMap { seasonNode ->
                    val seasonObj = seasonNode as? JsonObject ?: return@flatMap emptyList()
                    if (seasonObj.string("number") != season.toString()) return@flatMap emptyList()
                    seasonObj.array("episodes").flatMap { episodeNode ->
                        val episodeObj = episodeNode as? JsonObject ?: return@flatMap emptyList()
                        if (episodeObj.string("number") != episode.toString()) return@flatMap emptyList()
                        players("FrenchStream", episodeObj["versions"], episode)
                    }
                }
            }
        }

    /**
     * KissKH (Asian films and series) answers with direct streams. A title it has not looked up yet is
     * first reported as being retrieved: it is asked again a few times, so the other catalogs are not
     * held for long.
     */
    private suspend fun kisskh(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val path = if (isMovie) "/api/kisskh/movie/$tmdbId"
        else "/api/kisskh/tv/$tmdbId?season=$season&episode=$episode"
        // Its own timeouts and outcome: a slow or unfinished lookup must neither hold the other catalogs,
        // switch the API mirror, nor count as several answers.
        val client = httpClient.newBuilder()
            .callTimeout(KISSKH_CALL_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder().url(base + path).header("Accept", "application/json").build()
        var response: Pair<Int, String>? = null
        var retrieving = false
        withTimeoutOrNull(KISSKH_BUDGET_MS) {
            for (attempt in 0 until KISSKH_ATTEMPTS) {
                if (attempt > 0) delay(KISSKH_RETRY_MS)
                response = executeResponse(request, client = client)
                retrieving = response?.second?.contains("\"retrieval_in_progress\"") == true
                if (!retrieving) break
            }
        }
        val (code, body) = response ?: run {
            stats.networkFailure()
            return emptyList()
        }
        // Still being looked up counts as nothing found for now.
        if (retrieving || code !in 200..299) {
            stats.httpFailure(if (retrieving) 404 else code)
            return emptyList()
        }
        val payload = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (payload == null) {
            stats.parsingFailure()
            return emptyList()
        }
        stats.success()
        return kisskhSources(payload)
    }

    private fun kisskhSources(payload: JsonObject): List<StreamSource> {
        // Encrypted subtitle files are left out: only the plain ones are used.
        val subtitles = payload.array("subtitles").mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val mode = obj.jsonObjectValue("cipher")?.string("mode")
            if (mode != null && mode != "none") return@mapNotNull null
            val url = (obj.string("proxyUrl") ?: obj.string("sourceUrl"))?.takeIf { it.startsWith("https://") }
                ?: return@mapNotNull null
            val language = obj.string("lang") ?: return@mapNotNull null
            // The file address does not always end in an extension: the announced format says what it is.
            val mimeType = when (obj.string("format")?.lowercase()) {
                null, "vtt" -> StreamMedia.MIME_VTT
                "srt" -> StreamMedia.MIME_SRT
                else -> return@mapNotNull null
            }
            SubtitleTrack(url, language, obj.string("label") ?: language, mimeType)
        }.sortedBy { if (it.language.startsWith("fr", ignoreCase = true)) 0 else 1 }
        // The audio is the original one: French is only there as subtitles.
        val language = if (subtitles.any { it.language.startsWith("fr", ignoreCase = true) }) "VOSTFR" else "VO"
        return payload.array("sources").mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val format = when (obj.string("type")?.lowercase()) {
                "hls" -> "M3U8"
                "dash" -> "MPD"
                "mp4" -> "MP4"
                else -> return@mapNotNull null
            }
            val quality = obj.string("quality") ?: obj.string("label") ?: "Auto"
            // No server name in the label: every KissKH source then shares one playback memory.
            // Its CDNs serve without a Referer, and one naming their own host is not what they expect.
            toSource("KissKH", obj.string("url"), quality, language, format = format)
                ?.copy(subtitles = subtitles, headers = emptyMap())
        }
    }

    /**
     * Vodix gives the code of a video on its own player page. The page is shown as it is: reaching the
     * stream behind it takes an anti-robot proof of work, which is left to the page itself.
     */
    private suspend fun vodix(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val path = if (isMovie) "/api/vodix/movie/$tmdbId" else "/api/vodix/tv/$tmdbId/$season/$episode"
        val payload = getJson(base, path, stats) ?: return emptyList()
        val player = payload.string("base")?.trimEnd('/')?.takeIf { it.startsWith("https://") } ?: return emptyList()
        return payload.array("sources").take(MAX_VODIX_SOURCES).mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val code = obj.string("code")?.takeIf(VODIX_CODE::matches) ?: return@mapNotNull null
            val quality = obj.string("quality")
            toSource("Vodix", "$player/e/$code", quality, obj.string("language") ?: "?", quality)
        }
    }

    /** The hoster pages Movix groups as "Multi", listed with the title's TMDB sheet. */
    private suspend fun multi(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val path = if (isMovie) "/api/tmdb/movie/$tmdbId" else "/api/tmdb/tv/$tmdbId?season=$season&episode=$episode"
        val payload = getJson(base, path, stats) ?: return emptyList()
        val holder = if (isMovie) payload else payload.jsonObjectValue("current_episode") ?: return emptyList()
        return holder.array("player_links").mapNotNull { node ->
            val obj = node as? JsonObject ?: return@mapNotNull null
            val url = obj.string("decoded_url")?.trim() ?: return@mapNotNull null
            val host = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.") ?: return@mapNotNull null
            // The quality field is a sentence ("Vidéo HD / PAS DE PUBLICITE"): only the HD mark is kept.
            val quality = if (obj.string("quality")?.contains("HD") == true) "HD" else "Auto"
            toSource("Multi", url, quality, obj.string("language") ?: "?", host)
        }
    }

    /**
     * SwiftFlow's own player page, and the direct files the API announces: their address is only given once
     * the viewer has passed the site's check (see [swiftfluxSources]).
     */
    private suspend fun swiftFlow(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val path = if (isMovie) "/api/swiftflow/movie/$tmdbId"
        else "/api/swiftflow/tv/$tmdbId/season/$season?episode=$episode"
        val payload = getJson(base, path, stats) ?: return emptyList()
        val languages = if (isMovie) payload.jsonObjectValue("players")
        else payload.jsonObjectValue("episodes")?.jsonObjectValue(episode.toString())
        val playerSources = languages?.entries?.flatMap { (language, players) ->
            (players as? JsonArray)?.mapNotNull { node ->
                toSource("SwiftFlow", (node as? JsonObject)?.string("url"), "Auto", language)
            }.orEmpty()
        }.orEmpty()
        return playerSources + swiftfluxSources(payload, tmdbId, isMovie, season, episode)
    }

    private suspend fun swiftfluxSources(
        payload: JsonObject,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
    ): List<StreamSource> {
        val mp4 = payload.jsonObjectValue("mp4") ?: return emptyList()
        if (!mp4.boolean("available")) return emptyList()
        val entries = mp4.array("entries").mapNotNull { it as? JsonObject }
        if (entries.isEmpty()) return emptyList()
        val verification = manualVerification()
        val kind = if (isMovie) "movie" else "tv"
        return entries.mapNotNull { entry ->
            val index = entry.integer("index") ?: return@mapNotNull null
            val label = entry.string("label")?.takeIf { it.isNotBlank() } ?: "MP4"
            StreamSource(
                providerId = MovixProvider.PROVIDER_ID,
                id = "movix:swiftflux:$kind:$tmdbId:${season ?: 0}:${episode ?: 0}:$index",
                label = "Movix · SwiftFlux · $label",
                url = verification?.portalUrl.orEmpty(),
                kind = StreamKind.PROGRESSIVE,
                qualityLabel = entry.string("quality"),
                language = entry.string("language") ?: "VF",
                resolverKey = listOf("swiftflux", kind, tmdbId, season ?: 0, episode ?: 0, index).joinToString("|"),
                manualVerification = verification,
                unavailabilityReason = if (verification == null) {
                    AppStrings.get(Texts.movix_verification_unavailable)
                } else {
                    null
                },
            )
        }
    }

    private suspend fun manualVerification(): ManualSourceVerification? {
        val configuredPortal = context.config(MovixProvider.PROVIDER_ID, MovixProvider.PORTAL_KEY)
            ?.trim()?.takeIf { it.isNotEmpty() }
        val portal = if (configuredPortal == null) MovixProvider.DEFAULT_PORTAL
        else normalizeHttpsOrigin(configuredPortal) ?: return null
        return ManualSourceVerification(portal, siteKeyModuleUrl = null, SWIFTFLUX_ACTION)
    }

    /**
     * Finds the portal's key module: its name changes each time the site is published, so it is asked for when
     * the viewer chooses the source. The search never waits for it.
     */
    suspend fun prepareVerification(source: StreamSource): ProviderResult<StreamSource> {
        val verification = source.manualVerification
            ?: return ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_required)))
        val moduleUrl = turnstileKeyModuleUrl(verification.portalUrl)
            ?: return ProviderResult.Failure(ProviderError.Network(AppStrings.get(Texts.movix_verification_unavailable)))
        val export = siteKeyExport(moduleUrl)
            ?: return ProviderResult.Failure(ProviderError.Network(AppStrings.get(Texts.movix_verification_unavailable)))
        return ProviderResult.Success(
            source.copy(
                manualVerification = verification.copy(siteKeyModuleUrl = moduleUrl, siteKeyExport = export),
            ),
        )
    }

    /**
     * The name under which the key module exports the key of the visible check. The site's build shortens the
     * names, differently each time; the field the key is read from, `siteKey`, keeps its own.
     */
    private suspend fun siteKeyExport(moduleUrl: String): String? {
        val code = execute(
            Request.Builder().url(moduleUrl).header("Accept", "application/javascript").build(),
        )?.second
        if (code != null) {
            if (Regex("""\b$SITE_KEY_EXPORT\b""").containsMatchIn(code)) return SITE_KEY_EXPORT
            val variable = Regex("""([\w$]+)\s*=\s*[\w$]+\.siteKey\b""").find(code)?.groupValues?.get(1)
            val exports = Regex("""export\s*\{([^}]*)\}""").findAll(code).flatMap { it.groupValues[1].split(',') }
            for (export in exports) {
                val names = export.trim().split(Regex("""\s+as\s+"""))
                if (names.first() == variable) return names.last()
            }
        }
        AppLog.warn(TAG, "SwiftFlux verification key not found in its module")
        return null
    }

    private suspend fun turnstileKeyModuleUrl(portal: String): String? {
        val portalUrl = "$portal/".toHttpUrlOrNull() ?: return null
        val page = execute(
            Request.Builder().url(portalUrl).header("Accept", "text/html").build(),
        )?.second ?: run {
            AppLog.warn(TAG, "SwiftFlux verification portal unavailable host=${portalUrl.host}")
            return null
        }
        val scripts = Regex("""(?:src|href)=["']([^"']*/assets/[^"']+\.js)["']""", RegexOption.IGNORE_CASE)
            .findAll(page)
            .mapNotNull { portalUrl.resolve(it.groupValues[1])?.takeIf { url -> url.isHttps && url.host == portalUrl.host } }
            .distinct()
            .take(MAX_TURNSTILE_ASSETS)
        val modulePattern = Regex("""assets/turnstileKeys-[A-Za-z0-9_-]+\.js""", RegexOption.IGNORE_CASE)
        for (script in scripts) {
            val bundle = execute(
                Request.Builder().url(script).header("Accept", "application/javascript").build(),
            )?.second ?: continue
            val modulePath = modulePattern.find(bundle)?.value ?: continue
            val moduleUrl = portalUrl.resolve("/$modulePath") ?: continue
            if (moduleUrl.isHttps && moduleUrl.host == portalUrl.host) return moduleUrl.toString()
        }
        AppLog.warn(TAG, "SwiftFlux verification key module unavailable for portal host=${portalUrl.host}")
        return null
    }

    suspend fun resolveAfterVerification(
        source: StreamSource,
        verificationToken: String,
    ): ProviderResult<StreamSource> {
        val verification = source.manualVerification
            ?: return ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_required)))
        if (verificationToken.isBlank()) {
            return ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_required)))
        }
        val parts = source.resolverKey?.split('|')
            ?: return ProviderResult.Failure(ProviderError.Parsing())
        if (parts.size != 6 || parts[0] != SWIFTFLUX_PREFIX) {
            return ProviderResult.Failure(ProviderError.Parsing())
        }
        val kind = parts[1].takeIf { it == "movie" || it == "tv" }
            ?: return ProviderResult.Failure(ProviderError.Parsing())
        val tmdbId = parts[2].toLongOrNull()?.takeIf { it > 0 }
            ?: return ProviderResult.Failure(ProviderError.Parsing())
        val season = parts[3].toIntOrNull()?.takeIf { it > 0 }
        val episode = parts[4].toIntOrNull()?.takeIf { it > 0 }
        val index = parts[5].toIntOrNull()?.takeIf { it >= 0 }
            ?: return ProviderResult.Failure(ProviderError.Parsing())
        if (kind == "tv" && (season == null || episode == null)) {
            return ProviderResult.Failure(ProviderError.Parsing())
        }
        val base = resolveApiBase()
            ?: return ProviderResult.Failure(ProviderError.Network(AppStrings.get(Texts.movix_unreachable)))
        val requestBody = buildJsonObject {
            put("kind", kind)
            put("tmdbId", tmdbId)
            if (season != null) put("season", season)
            if (episode != null) put("episode", episode)
            put("index", index)
            put("turnstileToken", verificationToken)
            put("turnstileKind", "visible")
        }.toString().toRequestBody(JSON_MEDIA_TYPE)
        val request = Request.Builder()
            .url("$base/api/swiftflow/mp4/resolve")
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .header("Origin", verification.portalUrl)
            .header("Referer", "${verification.portalUrl}/")
            .post(requestBody)
            .build()
        val response = executeResponse(request)
            ?: return ProviderResult.Failure(ProviderError.Network(AppStrings.get(Texts.movix_unreachable)))
        val (code, body) = response
        if (code !in 200..299) {
            return if (code == 400 || code == 403) {
                ProviderResult.Failure(ProviderError.Unauthorized(AppStrings.get(Texts.source_verification_failed)))
            } else {
                ProviderResult.Failure(ProviderError.Http(code))
            }
        }
        val result = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return ProviderResult.Failure(ProviderError.Parsing())
        if (!result.boolean("success")) {
            return ProviderResult.Failure(
                ProviderError.NotFound(result.string("error") ?: AppStrings.get(Texts.movix_no_source)),
            )
        }
        val resolved = toSource(
            "SwiftFlux",
            result.string("url"),
            result.string("quality") ?: source.qualityLabel,
            result.string("language") ?: source.language,
            result.string("label") ?: source.label.substringAfterLast(" · "),
            "MP4",
        ) ?: return ProviderResult.Failure(ProviderError.Parsing())
        return ProviderResult.Success(
            resolved.copy(
                id = source.id,
                headers = mapOf(
                    "Origin" to verification.portalUrl,
                    "Referer" to "${verification.portalUrl}/",
                ),
                manualVerification = null,
                resolverKey = null,
            ),
        )
    }

    /**
     * The players Movix's watch page lists first ("Lecteur Movix 1", "Lecteur Movix 2", SeekStreaming), plus any
     * other link of the same list. The JSON gives only addresses: language and quality are read from the
     * release name the hoster shows for the file, when it answers in time.
     */
    private suspend fun links(
        base: String,
        tmdbId: Long,
        isMovie: Boolean,
        season: Int?,
        episode: Int?,
        stats: CatalogStats,
    ): List<StreamSource> {
        val payload = getJson(base, "/api/links/" + (if (isMovie) "movie" else "tv") + "/$tmdbId", stats) ?: return emptyList()
        val urls = if (isMovie) {
            linkUrls((payload["data"] as? JsonObject)?.get("links"))
        } else {
            payload.array("data").flatMap { node ->
                val obj = node as? JsonObject ?: return@flatMap emptyList()
                if (obj.string("season_number") == season.toString() &&
                    obj.string("episode_number") == episode.toString()
                ) linkUrls(obj["links"]) else emptyList()
            }
        }
        return coroutineScope {
            urls.distinct().map { url -> async { movixPlayer(url) } }.awaitAll().filterNotNull()
        }
    }

    private fun linkUrls(links: JsonElement?): List<String> =
        (links as? JsonArray)?.mapNotNull { node ->
            if (node is JsonPrimitive) node.content else (node as? JsonObject)?.string("url")
        }.orEmpty()

    private suspend fun movixPlayer(url: String): StreamSource? {
        val host = runCatching { URI(url.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.")
        val player = host?.let(::movixPlayerOf)
            ?: return toSource("Community", url, "Auto", "?", host)
        val release = release(player, url)
        val source = toSource(player.label, url, release?.let(::releaseQuality), release?.let(::releaseLanguage))
            ?: return null
        return source.copy(navigationAllowedHosts = source.navigationAllowedHosts + player.extraHosts)
    }

    internal enum class MovixPlayer(val label: String, val extraHosts: Set<String> = emptySet()) {
        ORIGIN("Lecteur Movix 1"),
        BYSE("Lecteur Movix 2"),

        // The SeekStreaming page sends itself on to its video host.
        SEEK("SeekStreaming", setOf("turboembed.com")),
    }

    internal fun movixPlayerOf(host: String): MovixPlayer? = when {
        host == "embedorigin.cc" -> MovixPlayer.ORIGIN
        host == "bysebuho.com" -> MovixPlayer.BYSE
        host == "embedseek.com" || host.endsWith(".embedseek.com") -> MovixPlayer.SEEK
        else -> null
    }

    /** Release names already read, by player address: a later visit labels the player at once. */
    private val releaseNames = ConcurrentHashMap<String, String>()

    /** Lookups still under way: they outlive a list that stopped waiting for them. */
    private val pendingReleases = HashMap<String, Deferred<String?>>()
    private val lookupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The release name of [url], waited for [DETAILS_TIMEOUT_MS] at most so a slow hoster does not hold back
     * the list. A hoster that answers later is still read, and its name kept for the next visit.
     */
    private suspend fun release(player: MovixPlayer, url: String): String? {
        releaseNames[url]?.let { return it }
        // Android 6 has no computeIfAbsent: the map is guarded by hand.
        val lookup = synchronized(pendingReleases) { pendingReleases.getOrPut(url) { releaseLookup(player, url) } }
        lookup.start()
        return withTimeoutOrNull(DETAILS_TIMEOUT_MS) { lookup.await() }
    }

    /** Started by [release] once it is registered, so it cannot finish before and leave a stale entry. */
    private fun releaseLookup(player: MovixPlayer, url: String): Deferred<String?> =
        lookupScope.async(start = CoroutineStart.LAZY) {
            try {
                releaseName(player, url)?.also { name ->
                    if (releaseNames.size < MAX_RELEASE_NAMES) releaseNames[url] = name
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                null
            } finally {
                synchronized(pendingReleases) { pendingReleases.remove(url) }
            }
        }

    /** The file name the hoster shows for this video, such as "Dune.2021.MULTi.TRUEFRENCH.1080p.WEB-DL". */
    private suspend fun releaseName(player: MovixPlayer, url: String): String? {
        val code = Regex("""/e/([A-Za-z0-9]{4,64})(?:[/?#]|$)""").find(url)?.groupValues?.get(1) ?: return null
        return when (player) {
            MovixPlayer.ORIGIN -> lookup(browserRequest("https://embedorigin.cc/e/$code", "text/html"))
                ?.let(::releaseFromPage)
            MovixPlayer.BYSE -> lookup(browserRequest("https://bysebuho.com/api/videos/$code/embed/details", "application/json"))
                ?.let { body ->
                    runCatching { json.parseToJsonElement(body).jsonObject.string("title") }.getOrNull()
                }?.takeIf(::looksLikeRelease)
            MovixPlayer.SEEK -> null
        }
    }

    /** The page carries several "title" values (the site's own title among them): the release is the tagged one. */
    internal fun releaseFromPage(page: String): String? =
        Regex(""""title"\s*:\s*"([^"]{3,300})"""").findAll(page.replace("\\\"", "\""))
            .map { it.groupValues[1] }
            .firstOrNull(::looksLikeRelease)

    /**
     * The blocking call itself is capped, longer than the list waits ([release] stops waiting first): a
     * stalled hoster would otherwise hold a thread up to the shared client's own limit.
     */
    private suspend fun lookup(request: Request): String? =
        executeResponse(request, client = lookupClient)
            ?.takeIf { (code, body) -> code in 200..299 && body.isNotBlank() }?.second

    private val lookupClient by lazy {
        httpClient.newBuilder().callTimeout(LOOKUP_CALL_TIMEOUT_MS, java.util.concurrent.TimeUnit.MILLISECONDS).build()
    }

    private fun looksLikeRelease(name: String): Boolean = releaseQuality(name) != null || releaseLanguage(name) != "?"

    /**
     * Only real heights count, as whole tokens: a year followed by a word ("2010 Partie 1", "1999 PROPER")
     * or a codec ("x264") is not a resolution.
     */
    internal fun releaseQuality(name: String): String? {
        val tags = releaseTags(name).uppercase()
        Regex("(?<![A-Z0-9])(4320|2160|1440|1080|720|576|540|480)[PI](?![A-Z0-9])").find(tags)?.let {
            return "${it.groupValues[1]}p"
        }
        return if (Regex("(?<![A-Z0-9])(4K|UHD)(?![A-Z0-9])").containsMatchIn(tags)) "2160p" else null
    }

    /** Language tags read after the title, so a title word ("The French Dispatch") is not taken for one. */
    internal fun releaseLanguage(name: String): String = languageFromName(releaseTags(name))

    /** The part after the year or the SxxEyy mark, where release tags live; the whole name when neither is there. */
    private fun releaseTags(name: String): String {
        val mark = Regex("""(?<![0-9])(?:19|20)[0-9]{2}(?![0-9])|(?<![A-Za-z0-9])S[0-9]{1,2}E[0-9]{1,3}""", RegexOption.IGNORE_CASE)
            .find(name) ?: return name
        return name.substring(mark.range.last + 1)
    }

    private fun browserRequest(url: String, accept: String): Request =
        Request.Builder()
            .url(url)
            .header("Accept", accept)
            .header("Accept-Language", "fr-FR,fr;q=0.9,en;q=0.8")
            .header("Referer", "https://movix.ninja/")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/145.0.0.0 Safari/537.36")
            .build()

    private fun players(source: String, languages: JsonElement?, episode: Int? = null): List<StreamSource> {
        val languageObject = languages as? JsonObject ?: return emptyList()
        return languageObject.entries.flatMap { (language, value) ->
            val array = ((value as? JsonObject)?.get("players") as? JsonArray)
                ?: (value as? JsonArray)
                ?: return@flatMap emptyList()
            array.mapNotNull { node ->
                val player = node as? JsonObject ?: return@mapNotNull null
                if (episode != null) {
                    val playerEpisode = player.string("episode") ?: player.integer("episode")?.toString()
                    if (playerEpisode != null && playerEpisode != episode.toString()) return@mapNotNull null
                }
                val server = player.string("name") ?: player.string("server") ?: player.string("player") ?: player.string("label")
                val quality = player.string("quality") ?: player.string("label") ?: server
                toSource(source, player.string("url") ?: player.string("link"), quality, language, server)
            }
        }
    }

    private suspend fun getJson(base: String, path: String, stats: CatalogStats): JsonObject? {
        val request = Request.Builder().url(base + path).header("Accept", "application/json").build()
        var response = executeResponse(request)
        if (response == null) {
            val retryBase = refreshApiBase(base)
            if (retryBase != null && retryBase != base) {
                response = executeResponse(request.newBuilder().url(retryBase + path).build())
            }
        }
        if (response == null) {
            stats.networkFailure()
            return null
        }
        val (code, body) = response
        if (code !in 200..299) {
            stats.httpFailure(code)
            return null
        }
        val payload = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (payload == null) {
            stats.parsingFailure()
        } else {
            stats.success()
        }
        return payload
    }

    /**
     * The status and body of [request]. A body larger than [MAX_RESPONSE_BYTES] is dropped (read as empty) rather
     * than buffered, and [readBody] = false skips the body when only the status matters.
     */
    private suspend fun executeResponse(
        request: Request,
        readBody: Boolean = true,
        client: okhttp3.OkHttpClient = httpClient,
    ): Pair<Int, String>? = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                val body = if (readBody) response.body?.let(::readCapped) else null
                if (body.isNullOrBlank()) response.code to "" else response.code to body
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.warn(TAG, "Movix request failed host=${request.url.host}; type=${error.javaClass.simpleName}")
            null
        }
    }

    private fun readCapped(body: okhttp3.ResponseBody): String {
        val source = body.source()
        source.request(MAX_RESPONSE_BYTES + 1)
        if (source.buffer.size > MAX_RESPONSE_BYTES) return ""
        return source.buffer.readString(body.contentType()?.charset() ?: Charsets.UTF_8)
    }

    private suspend fun execute(request: Request): Pair<Int, String>? =
        executeResponse(request)?.takeIf { (code, body) -> code in 200..299 && body.isNotBlank() }

    private fun toSource(
        source: String,
        url: String?,
        quality: String? = "Auto",
        language: String? = "?",
        server: String? = null,
        format: String? = null,
    ): StreamSource? {
        val cleanUrl = url?.trim()?.takeIf { it.startsWith("https://") } ?: return null
        val label = buildString {
            append("Movix · ").append(source)
            if (!server.isNullOrBlank()) append(" · ").append(server)
        }
        val kind = classifyKind(cleanUrl, format)
        val uri = runCatching { URI(cleanUrl) }.getOrNull()
        val host = uri?.host?.lowercase()?.takeIf { it.isNotBlank() }
        val headers = if (kind != StreamKind.WEB_EMBED && host != null) {
            mapOf("Referer" to "${uri.scheme}://$host/")
        } else emptyList<Pair<String, String>>().toMap()
        val navigationHosts = if (kind == StreamKind.WEB_EMBED && host != null) {
            setOf(host) + RELAY_HOSTS[host].orEmpty()
        } else emptySet()
        val resolverKey = if (kind == StreamKind.WEB_EMBED &&
            host?.contains("vidzy", ignoreCase = true) == true
        ) cleanUrl else null
        return StreamSource(
            providerId = MovixProvider.PROVIDER_ID,
            // The language is part of the id: the same player listed in VF and VOSTFR stays two distinct rows.
            id = "movix:${source}:${server ?: ""}:${normalizeLanguage(language).orEmpty()}:${cleanUrl}",
            label = label,
            url = cleanUrl,
            kind = kind,
            qualityLabel = qualityLabel(quality),
            language = normalizeLanguage(language),
            headers = headers,
            navigationAllowedHosts = navigationHosts,
            resolverKey = resolverKey,
        )
    }

    internal fun classifyKind(url: String, format: String?): StreamKind {
        val type = format?.uppercase()
        // The extension is read from the path only: '.mov' in a host such as movie4k.to is not a video file.
        val path = runCatching { URI(url).path }.getOrNull().orEmpty().lowercase()
        return when {
            type == "M3U8" || path.endsWith(".m3u8") -> StreamKind.HLS
            type == "MPD" || path.endsWith(".mpd") -> StreamKind.DASH
            type == "MP4" || path.endsWith(".mp4") || path.endsWith(".webm") ||
                path.endsWith(".m4v") || path.endsWith(".mov") || path.endsWith(".mkv") -> StreamKind.PROGRESSIVE
            else -> StreamKind.WEB_EMBED
        }
    }

    private fun normalizeHttpsOrigin(value: String?): String? {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val withScheme = if (clean.startsWith("http://") || clean.startsWith("https://")) clean else "https://$clean"
        val uri = runCatching { URI(withScheme) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) || uri.host.isNullOrBlank() ||
            uri.userInfo != null || (uri.port != -1 && uri.port != 443)
        ) return null
        return "https://${uri.host}${if (uri.port > 0) ":${uri.port}" else ""}"
    }

    private fun qualityLabel(value: String?): String? =
        com.darkflix.tv.download.SourceMetadataParser.qualityInfo(value).label
            ?: value?.trim()?.takeIf { it.uppercase() in NAMED_QUALITIES }

    private fun normalizeLanguage(value: String?): String? =
        com.darkflix.tv.download.SourceMetadataParser.canonicalLanguageTag(value)

    internal fun languageFromName(name: String): String =
        listOf(
            "MULTI" to "MULTI",
            "VOSTFR" to "VOSTFR",
            "SUBFRENCH" to "VOSTFR",
            "VF" to "VF",
            "VF2" to "VF",
            "VFF" to "VF",
            "VFF2" to "VF",
            "VFI" to "VF",
            "VFQ" to "VF",
            "TRUEFRENCH" to "VF",
            "FRENCH" to "VF",
            "VO" to "VO",
        ).firstOrNull { (tag, _) ->
            Regex("(?<![A-Z0-9])$tag(?![A-Z0-9])").containsMatchIn(name.uppercase())
        }?.second ?: "?"

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.integer(key: String): Int? = string(key)?.toIntOrNull()
    private fun JsonObject.boolean(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun JsonObject.jsonObjectValue(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.array(key: String): List<JsonElement> =
        (this[key] as? JsonArray)?.toList().orEmpty()
    private fun JsonArray?.orEmpty(): List<JsonElement> = this?.toList().orEmpty()

    private companion object {
        /** Client that reads a Vidzy page, checks its stream and plays it. */
        const val VIDZY_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 Chrome/145.0.0.0 Safari/537.36"

        /** Pages that only send on to the player of another host, which the embed must be let through to. */
        val RELAY_HOSTS = mapOf("trakx.lol" to setOf("bysebuho.com"))

        const val TAG = "DarkFlixMovix"
        const val SWIFTFLUX_PREFIX = "swiftflux"
        const val SWIFTFLUX_ACTION = "swiftflow"
        const val DETAILS_TIMEOUT_MS = 4_000L
        const val LOOKUP_CALL_TIMEOUT_MS = 15_000L
        const val MAX_RELEASE_NAMES = 500
        const val SEGMENT_TIMEOUT_MS = 5_000L
        const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024
        const val KISSKH_ATTEMPTS = 4
        const val KISSKH_RETRY_MS = 2_000L
        const val KISSKH_CALL_TIMEOUT_MS = 5_000L
        const val KISSKH_BUDGET_MS = 8_000L
        const val MAX_VODIX_SOURCES = 4
        const val MAX_TURNSTILE_ASSETS = 12
        const val SITE_KEY_EXPORT = "TURNSTILE_SITE_KEY"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val VODIX_CODE = Regex("[A-Za-z0-9_-]{4,64}")
        val NAMED_QUALITIES = setOf("4K", "2K", "UHD", "FHD", "HD", "SD")
        const val MOVIX_ADDRESSES_URL = "https://movix.online/address.json"
        val FALLBACK_API_BASES = listOf(
            MovixProvider.DEFAULT_API,
            "https://api.movix.tokyo",
            "https://api.movix.miami",
            "https://api.movix.dog",
            "https://api.movix.luxe",
            "https://api.movix.college",
            "https://api.movix.men",
            "https://api.movix.fun",
            "https://api.movix.show",
            "https://api.movix.date",
            "https://api.movix.chat",
            "https://api.movix.golf",
            "https://api.movix.cloud",
            "https://api.movix.cash",
        )
    }
}
