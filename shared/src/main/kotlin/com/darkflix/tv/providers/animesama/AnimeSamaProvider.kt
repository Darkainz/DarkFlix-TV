package com.darkflix.tv.providers.animesama

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.catalog.AnimeSamaSeason
import com.darkflix.tv.data.catalog.activeAnimeSamaHost
import com.darkflix.tv.data.catalog.filterAnimeSamaSeasonsForLanguage
import com.darkflix.tv.data.catalog.isAnimeSamaCatalogUrl
import com.darkflix.tv.data.metadata.matchKitsuMetadata
import com.darkflix.tv.data.search.AnimeCatalogAvailability
import com.darkflix.tv.data.search.AnimeSearchFailure
import com.darkflix.tv.data.search.AnimeSearchFailureKind
import com.darkflix.tv.data.search.AnimeSearchPhase
import com.darkflix.tv.data.search.firstAnimeSeasonNumber
import com.darkflix.tv.data.search.toAnimeSamaFailure
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.PlayerOption
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.domain.model.catalogVersionOption
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.providers.kitsu.KitsuMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.IOException

/**
 * Anime-Sama adapter (LiliWatch anime source, enabled by default as in LiliWatch).
 *
 * It reuses the existing LiliWatch pieces and adds no new scraping capability: Kitsu identification then
 * Anime-Sama verification for search, the HTML connector for details and episodes, and the playback
 * provider for readers. Every site request goes through one rate-limited client.
 */
class AnimeSamaProvider internal constructor(
    private val context: ProviderContext,
    private val deps: AnimeSamaDependencies,
) : MediaProvider, ResolvableStreams {
    constructor(context: ProviderContext) : this(context, AnimeSamaDependencies.create(context))

    override val info: ProviderInfo = ProviderInfo(
        id = ANIME_SAMA_ID,
        displayName = "Anime-Sama",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.METADATA, ProviderCapability.STREAMS),
        supportedTypes = setOf(MediaType.ANIME),
        metadataPriority = 20,
        enabledByDefault = true,
        // Search chains Kitsu then up to four site requests spaced by 3 s: a cold search needs ~20-30 s.
        timeoutMillis = 60_000L,
        description = "Catalogue d’animes (VOSTFR / VF) : recherche, saisons, épisodes et lecteurs.",
        descriptionKey = Texts.provider_animesama_description,
    )

    // ------------------------------------------------------------------ search

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
        if (MediaType.ANIME !in types || query.trim().length < MIN_QUERY_LENGTH) {
            return ProviderResult.Success(emptyList())
        }
        return guarded {
            deps.domain?.ensureLoaded()
            // The repository emits progressively; only its final state is the verified answer.
            val finalState = deps.searchRepository.search(query).flowOn(Dispatchers.IO).lastOrNull()
                ?: return@guarded ProviderResult.Success(emptyList())
            val available = finalState.candidates
                .filter { it.availability == AnimeCatalogAvailability.AVAILABLE && it.catalogEntry != null }
                .map { candidate -> candidate.anime.withProviderId() }
            if (finalState.phase == AnimeSearchPhase.ERROR && available.isEmpty()) {
                // A typed error (Network, Timeout, Http, Parsing) with a French message the search screen shows.
                ProviderResult.Failure(
                    finalState.failure?.toProviderError()
                        ?: ProviderError.Network(finalState.message ?: AppStrings.get(Texts.animesama_unavailable)),
                )
            } else {
                ProviderResult.Success(available)
            }
        }
    }

    private fun Media.withProviderId(): Media {
        val slug = sources.firstOrNull { it.providerId == ANIME_SAMA_ID }?.itemId
        return copy(id = externalIds.canonicalKey(isFilm) ?: "$ANIME_SAMA_ID:$slug")
    }

    // ----------------------------------------------------------------- details

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> {
        if (ref.providerId != ANIME_SAMA_ID) return ProviderResult.Failure(ProviderError.NotFound())
        return guarded {
            deps.domain?.ensureLoaded()
            loadMedia(ref)?.let { ProviderResult.Success(it) }
                ?: ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.animesama_page_failed)))
        }
    }

    /** Details payload, cached: the site is slow and rate limited. */
    private suspend fun loadMedia(ref: ProviderRef): Media? {
        val cacheKey = "$DETAILS_CACHE_PREFIX${context.language().code}:${ref.itemId}"
        context.cache.get(cacheKey)?.let { cached ->
            runCatching { context.json.decodeFromString<Media>(cached) }.getOrNull()?.let { return it }
            context.cache.remove(cacheKey)
        }
        val entry = AnimeSamaSearchEntry(
            slug = ref.itemId,
            title = ref.itemId,
            detailUrl = ref.locator ?: "https://$activeAnimeSamaHost/catalogue/${ref.itemId}/",
            posterUrl = null,
        )
        val details = withContext(Dispatchers.IO) { deps.site.getDetails(entry) } ?: return null
        val sourceSeasons = details.seasons.filter { it.contentType != "Scan" }
        val kitsuMatches = safely(emptyList()) { deps.metadata.searchAll(details.title) }
        val mainKitsu = matchKitsuMetadata(details.title, kitsuMatches)
        val baseTitle = mainKitsu?.title?.takeIf { it.isNotBlank() } ?: details.title
        val alternativeTitles = (mainKitsu?.alternativeTitles.orEmpty() + baseTitle)
            .filterNot { it.equals(details.title, ignoreCase = true) }
            .distinct()

        var degraded = mainKitsu == null
        val seasons = sourceSeasons.mapIndexed { index, season ->
            val kitsu = resolveKitsuSeason(baseTitle, season, kitsuMatches, deps.metadata)
            val seasonId = catalogSeasonId(ref.itemId, season.url)
            val episodes = if (index == 0) {
                val references = safely(null) { deps.site.getEpisodes(season.url) }
                if (references == null) degraded = true
                buildEpisodeArtwork(
                    seasonId = seasonId,
                    title = baseTitle,
                    alternativeTitles = alternativeTitles,
                    season = season,
                    episodes = references.orEmpty(),
                    kitsuId = kitsu?.kitsuId,
                    catalogPosterUrl = details.posterUrl,
                    metadataProvider = deps.metadata,
                    thumbnailSource = deps.thumbnails,
                )
            } else {
                emptyList()
            }
            season.toSeason(seasonId, index, kitsu?.kitsuId, episodes, loaded = index == 0 && episodes.isNotEmpty())
        }

        val externalIds = com.darkflix.tv.domain.model.ExternalIds(kitsuId = mainKitsu?.kitsuId)
        val media = Media(
            id = externalIds.canonicalKey(isFilm = false) ?: "$ANIME_SAMA_ID:${ref.itemId}",
            title = details.title,
            type = MediaType.ANIME,
            alternativeTitles = alternativeTitles,
            synopsis = details.synopsis ?: mainKitsu?.synopsis.orEmpty(),
            genres = mainKitsu?.genres.orEmpty(),
            releaseYear = mainKitsu?.releaseYear,
            posterUrl = mainKitsu?.posterUrl ?: details.posterUrl,
            seasons = seasons,
            externalIds = externalIds,
            sources = listOf(ref.copy(locator = entry.detailUrl)),
            isFilm = details.isFilm,
            availableLanguages = details.availableLanguages,
            languageSeasonUrls = details.languageSeasonUrls,
            catalogPosterUrl = details.posterUrl,
        )
        val ttl = if (degraded) DEGRADED_TTL_MS else DETAILS_TTL_MS
        context.cache.put(cacheKey, context.json.encodeToString(media), ttl)
        return media
    }

    private fun AnimeSamaSeason.toSeason(
        seasonId: String,
        index: Int,
        kitsuId: String?,
        episodes: List<Episode>,
        loaded: Boolean,
    ) = Season(
        id = seasonId,
        number = seasonNumber ?: (index + 1),
        title = name,
        episodes = episodes,
        providerId = ANIME_SAMA_ID,
        sourceUrl = url,
        language = language,
        contentType = contentType,
        kitsuId = kitsuId,
        sourceSeasonNumber = seasonNumber,
        episodeCount = episodes.size.takeIf { loaded },
    )

    // ---------------------------------------------------------------- episodes

    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> {
        // A cached season URL may be on a former host: the persisted domain must be known before it is checked.
        deps.domain?.ensureLoaded()
        val seasonUrl = season.sourceUrl?.takeIf(::isAnimeSamaCatalogUrl)
            ?: return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.animesama_season_no_source)))
        if (season.episodes.isNotEmpty()) return ProviderResult.Success(season.episodes)
        return guarded {
            val cacheKey = "$EPISODES_CACHE_PREFIX${context.language().code}:$seasonUrl"
            context.cache.get(cacheKey)?.let { cached ->
                runCatching { context.json.decodeFromString(ListSerializer(Episode.serializer()), cached) }
                    .getOrNull()?.let { return@guarded ProviderResult.Success(it) }
            }
            val media = loadMedia(ref)
            val siteSeason = AnimeSamaSeason(
                name = season.title,
                url = seasonUrl,
                language = season.language,
                contentType = season.contentType,
                seasonNumber = season.sourceSeasonNumber,
            )
            val references = withContext(Dispatchers.IO) { deps.site.getEpisodes(seasonUrl) }
            val episodes = buildEpisodeArtwork(
                seasonId = season.id,
                title = media?.title ?: ref.itemId,
                alternativeTitles = media?.alternativeTitles.orEmpty(),
                season = siteSeason,
                episodes = references,
                kitsuId = season.kitsuId,
                catalogPosterUrl = media?.catalogPosterUrl,
                metadataProvider = deps.metadata,
                thumbnailSource = deps.thumbnails,
            )
            if (episodes.isNotEmpty()) {
                context.cache.put(cacheKey, context.json.encodeToString(ListSerializer(Episode.serializer()), episodes), DETAILS_TTL_MS)
            }
            ProviderResult.Success(episodes)
        }
    }

    // ----------------------------------------------------------------- streams

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
        val ref = request.ref?.takeIf { it.providerId == ANIME_SAMA_ID }
            ?: return ProviderResult.Success(emptyList())
        return guarded {
            deps.domain?.ensureLoaded()
            val media = loadMedia(ref)
                ?: return@guarded ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.animesama_page_not_found)))
            val wantsFilm = media.isFilm || request.media.isFilm || request.media.type == MediaType.MOVIE
            if (!wantsFilm && request.episode == null) return@guarded ProviderResult.Success(emptyList())
            var season = matchSeasonForRequest(media.seasons, request.season, wantsFilm)
            var episodeNumber = request.episode?.number ?: 1
            // Kitsu numbers a long series from its first episode in one season; the sagas of Anime-Sama
            // each start again at 1, so the episode is looked for in the saga whose range holds it.
            if (!wantsFilm && request.season?.providerId == KitsuMapper.PROVIDER_ID) {
                val announced = firstAnimeSeasonNumber(listOf(request.media.title) + request.media.alternativeTitles)
                    ?.takeIf { it >= 2 }
                if (announced != null) {
                    // Kitsu gives each later season its own title ("2nd Season"), numbered from its first
                    // episode: it is the season of that number on the page, or nothing rather than season 1.
                    season = media.seasons.firstOrNull { candidate ->
                        candidate.contentType == "Série" && (candidate.sourceSeasonNumber ?: candidate.number) == announced
                    }
                } else {
                    locateAbsoluteEpisode(media.seasons, episodeNumber)?.let { (saga, local) ->
                        season = saga
                        episodeNumber = local
                    }
                }
            }
            val matched = season ?: return@guarded ProviderResult.Success(emptyList())
            val seasonUrl = matched.sourceUrl?.takeIf(::isAnimeSamaCatalogUrl)
                ?: return@guarded ProviderResult.Success(emptyList())

            val sources = mutableListOf<StreamSource>()
            val readers = withContext(Dispatchers.IO) { deps.playback.listReaders(seasonUrl, episodeNumber) }
            sources += readers.mapNotNull { it.toSource(seasonUrl, episodeNumber) }

            val currentVersion = catalogVersionOption(matched.language)
            media.languageSeasonUrls.forEach { (version, languageUrl) ->
                if (version == currentVersion) return@forEach
                // Try the direct /vostfr/ <-> /vf/ path swap first (zero extra rate-limited request).
                // Only fall back to scraping the language's season list when that URL yields no reader.
                val directUrl = sameSeasonInVersion(seasonUrl, languageUrl)
                val directReaders = if (directUrl != null) {
                    safely(emptyList()) { withContext(Dispatchers.IO) { deps.playback.listReaders(directUrl, episodeNumber) } }
                } else {
                    emptyList()
                }
                if (directUrl != null && directReaders.isNotEmpty()) {
                    sources += directReaders.mapNotNull { it.toSource(directUrl, episodeNumber) }
                } else {
                    val fallbackUrl = (safely(null) { findSeasonUrlInVersion(version, languageUrl, matched) } ?: directUrl)
                        ?: return@forEach
                    val fallbackReaders = if (fallbackUrl == directUrl) {
                        directReaders
                    } else {
                        safely(emptyList()) { withContext(Dispatchers.IO) { deps.playback.listReaders(fallbackUrl, episodeNumber) } }
                    }
                    sources += fallbackReaders.mapNotNull { it.toSource(fallbackUrl, episodeNumber) }
                }
            }
            ProviderResult.Success(sources.distinctBy { it.id })
        }
    }

    private fun PlayerOption.toSource(seasonUrl: String, episodeNumber: Int): StreamSource? {
        val reference = referenceId ?: return null
        val language = languageLabel(language).takeIf { it.isNotBlank() }
        return StreamSource(
            providerId = ANIME_SAMA_ID,
            id = "$ANIME_SAMA_ID:$language:$id",
            label = label,
            url = seasonUrl,
            kind = StreamKind.WEB_EMBED,
            language = language,
            resolverKey = ResolverKey(seasonUrl, episodeNumber, reference).encode(),
        )
    }

    /** The season of the other language version matching [season] (same number, or same name). */
    private suspend fun findSeasonUrlInVersion(version: String, languageUrl: String, season: Season): String? {
        val seasons = languageSeasons(languageUrl)
        val candidates = filterAnimeSamaSeasonsForLanguage(seasons, version)
        val number = season.sourceSeasonNumber
        return candidates.firstOrNull { candidate ->
            candidate.contentType == season.contentType &&
                ((number != null && candidate.seasonNumber == number) ||
                    candidate.name.equals(season.title, ignoreCase = true))
        }?.url
    }

    /**
     * The season page of another version when that version's season list does not give it. The list names the
     * current season with the link of the first version (the VF page of a season points its own entry to the
     * VOSTFR page), so the season is searched for in vain; its address differs only by the version segment, which
     * [languageUrl] (the page the site links for that version) shows.
     */
    private fun sameSeasonInVersion(seasonUrl: String, languageUrl: String): String? {
        val segment = VERSION_SEGMENT.find(languageUrl)?.groupValues?.get(1)?.lowercase() ?: return null
        if (!VERSION_SEGMENT.containsMatchIn(seasonUrl)) return null
        return VERSION_SEGMENT.replace(seasonUrl, "/$segment/").takeIf { it != seasonUrl && isAnimeSamaCatalogUrl(it) }
    }

    private suspend fun languageSeasons(languageUrl: String): List<AnimeSamaSeason> {
        val cacheKey = "$LANGUAGE_CACHE_PREFIX$languageUrl"
        val serializer = ListSerializer(AnimeSamaSeason.serializer())
        context.cache.get(cacheKey)?.let { cached ->
            runCatching { context.json.decodeFromString(serializer, cached) }.getOrNull()?.let { return it }
        }
        val seasons = withContext(Dispatchers.IO) { deps.site.getSeasonsForLanguage(languageUrl) }
        if (seasons.isNotEmpty()) context.cache.put(cacheKey, context.json.encodeToString(serializer, seasons), DETAILS_TTL_MS)
        return seasons
    }

    // ----------------------------------------------------------------- resolve

    override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> {
        val rawKey = source.resolverKey ?: return ProviderResult.Success(source)
        val key = ResolverKey.decode(rawKey)
            ?: return ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.animesama_bad_player)))
        return guarded {
            val resolved = withContext(Dispatchers.IO) {
                deps.playback.resolvePlaybackDetailed(key.seasonUrl, key.episodeNumber, key.referenceId)
            } ?: return@guarded ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(Texts.animesama_player_unavailable)))
            val origin = resolved.embedUrl?.let(::originOf)
            val headers = if (origin != null) mapOf("Referer" to "$origin/", "Origin" to origin) else emptyMap()
            ProviderResult.Success(
                source.copy(
                    url = resolved.url,
                    kind = classifyStreamUrl(resolved.url),
                    headers = headers,
                    resolverKey = null,
                ),
            )
        }
    }

    // ---------------------------------------------------------------- plumbing

    /** Turns expected failures into [ProviderResult.Failure]; cancellation always propagates. */
    private inline fun <T> guarded(block: () -> ProviderResult<T>): ProviderResult<T> = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        ProviderResult.Failure(error.toProviderError())
    }

    private fun Exception.toProviderError(): ProviderError = when {
        this is AnimeSamaHttpException && statusCode == 404 -> ProviderError.NotFound()
        this is IOException || this is SerializationException -> toAnimeSamaFailure().toProviderError()
        else -> ProviderError.Unknown()
    }

    private fun AnimeSearchFailure.toProviderError(): ProviderError = when (kind) {
        AnimeSearchFailureKind.TIMEOUT -> ProviderError.Timeout(message)
        AnimeSearchFailureKind.HTTP -> ProviderError.Http(httpStatus ?: 0, message)
        AnimeSearchFailureKind.PARSING -> ProviderError.Parsing(message)
        AnimeSearchFailureKind.NETWORK -> ProviderError.Network(message)
    }

    private companion object {
        const val MIN_QUERY_LENGTH = 2
        val VERSION_SEGMENT = Regex("""/(vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)/?$""", RegexOption.IGNORE_CASE)
        // v2: the key holds the app language, as the cached titles do ("Épisode 3" / "Episode 3").
        const val DETAILS_CACHE_PREFIX = "anime-sama:details:v2:"
        const val EPISODES_CACHE_PREFIX = "anime-sama:episodes:v2:"
        const val LANGUAGE_CACHE_PREFIX = "anime-sama:languages:v1:"
        const val DETAILS_TTL_MS = 6L * 60L * 60L * 1000L
        const val DEGRADED_TTL_MS = 10L * 60L * 1000L
    }
}
