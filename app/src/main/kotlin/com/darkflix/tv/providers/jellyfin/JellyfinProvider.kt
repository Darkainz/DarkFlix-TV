package com.darkflix.tv.providers.jellyfin

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl

/**
 * The user's own Jellyfin server (10.9 / 10.10 API). Configured with `serverUrl` and `apiKey`
 * (Settings); every operation answers [ProviderResult.Unsupported] until both are set.
 *
 * Streams are direct-play progressive sources plus an HLS (h264/aac) transcode per media source;
 * see [JellyfinServer] for how authentication is carried.
 */
class JellyfinProvider(
    private val context: ProviderContext,
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = JELLYFIN_PROVIDER_ID,
        displayName = "Jellyfin",
        capabilities = setOf(
            ProviderCapability.SEARCH,
            ProviderCapability.CATALOG,
            ProviderCapability.METADATA,
            ProviderCapability.STREAMS,
        ),
        supportedTypes = MediaType.entries.toSet(),
        metadataPriority = 50,
        description = "Votre serveur multimédia personnel Jellyfin : vos propres films et séries.",
        descriptionRes = R.string.provider_jellyfin_description,
        configFields = listOf(
            ProviderConfigField("serverUrl", "Adresse du serveur", hint = "http://192.168.1.10:8096", labelRes = R.string.provider_jellyfin_server),
            ProviderConfigField(
                "apiKey", "Clé d’API", secret = true, hint = "Tableau de bord › Clés d’API",
                labelRes = R.string.provider_jellyfin_api_key, hintRes = R.string.provider_jellyfin_api_key_hint,
            ),
        ),
    )

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> = withServer { server ->
        val term = query.trim()
        if (term.isEmpty()) return@withServer ProviderResult.Success(emptyList())
        listItems(
            server,
            "searchTerm" to term, "IncludeItemTypes" to "Movie,Series", "Recursive" to "true",
            "Fields" to LIST_FIELDS, "Limit" to SEARCH_LIMIT.toString(),
        ).map { items -> items.filter { it.type in types } }
    }

    override suspend fun catalog(section: CatalogSection, page: Int): ProviderResult<List<Media>> = withServer { server ->
        val filter: List<Pair<String, String>> = when (section) {
            CatalogSection.NEW_RELEASES -> listOf("IncludeItemTypes" to "Movie,Series", "SortBy" to "DateCreated")
            CatalogSection.MOVIES -> listOf("IncludeItemTypes" to "Movie", "SortBy" to "CommunityRating,SortName")
            CatalogSection.SERIES -> listOf("IncludeItemTypes" to "Series", "SortBy" to "CommunityRating,SortName")
            CatalogSection.ANIME -> listOf("IncludeItemTypes" to "Movie,Series", "Genres" to "Anime", "SortBy" to "DateCreated")
            CatalogSection.DOCUMENTARIES ->
                listOf("IncludeItemTypes" to "Movie,Series", "Genres" to "Documentary", "SortBy" to "DateCreated")
            CatalogSection.CARTOONS ->
                listOf("IncludeItemTypes" to "Movie,Series", "Genres" to "Animation", "SortBy" to "DateCreated")
            CatalogSection.TRENDING -> return@withServer ProviderResult.Success(emptyList())
        }
        val start = (page.coerceAtLeast(1) - 1) * PAGE_SIZE
        listItems(
            server,
            *filter.toTypedArray(),
            "SortOrder" to "Descending", "Recursive" to "true", "Fields" to LIST_FIELDS,
            "StartIndex" to start.toString(), "Limit" to PAGE_SIZE.toString(),
        ).map { items ->
            // "Animation" also tags anime: keep each title in the row that matches its refined type.
            when (section) {
                CatalogSection.CARTOONS -> items.filter { it.type == MediaType.CARTOON }
                else -> items
            }
        }
    }

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> = withServer { server ->
        if (ref.providerId != JELLYFIN_PROVIDER_ID) return@withServer ProviderResult.Failure(ProviderError.NotFound())
        val item = when (val result = get(server, server.url("Items", ref.itemId, query = listOf("Fields" to DETAIL_FIELDS)))) {
            is ProviderResult.Success -> result.value.asObject()
                ?: return@withServer ProviderResult.Failure(ProviderError.Parsing())
            is ProviderResult.Failure -> return@withServer result
            ProviderResult.Unsupported -> return@withServer ProviderResult.Unsupported
        }
        val seasons = if (item["Type"].text() == "Series") loadSeasons(server, ref.itemId).getOrEmpty() else emptyList()
        mediaFrom(server, item, seasons)?.let { ProviderResult.Success(it) }
            ?: ProviderResult.Failure(ProviderError.NotFound(AppStrings.get(R.string.jellyfin_not_found)))
    }

    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> = withServer { server ->
        val seasonId = resolveSeasonId(server, ref.itemId, season)
            ?: return@withServer ProviderResult.Failure(ProviderError.NotFound())
        val url = server.url(
            "Shows", ref.itemId, "Episodes",
            query = listOf("seasonId" to seasonId, "Fields" to "Overview"),
        )
        when (val result = get(server, url)) {
            is ProviderResult.Success -> ProviderResult.Success(
                result.value.items().orEmpty().mapNotNull { episodeFrom(server, it) }.sortedBy { it.number },
            )
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> = withServer { server ->
        val itemId = when (val located = locatePlayableItem(server, request)) {
            is ProviderResult.Success -> located.value ?: return@withServer ProviderResult.Success(emptyList())
            is ProviderResult.Failure -> return@withServer located
            ProviderResult.Unsupported -> return@withServer ProviderResult.Unsupported
        }
        when (val sources = loadMediaSources(server, itemId)) {
            is ProviderResult.Success -> ProviderResult.Success(streamsFrom(server, itemId, sources.value))
            is ProviderResult.Failure -> sources
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    // ---- item location -------------------------------------------------------------------------

    /** Id of the Jellyfin movie or episode to play, null when the server does not have it. */
    private suspend fun locatePlayableItem(server: JellyfinServer, request: StreamRequest): ProviderResult<String?> {
        val own = request.ref?.takeIf { it.providerId == JELLYFIN_PROVIDER_ID }
        val episodeId = request.episode?.sourceReference.takeIf { own != null && request.episode?.id?.startsWith("jellyfin:") == true }
        if (episodeId != null) return ProviderResult.Success(episodeId)

        val titleId = if (own != null) own.itemId else when (val found = findByExternalIdOrTitle(server, request.media)) {
            is ProviderResult.Success -> found.value ?: return found
            is ProviderResult.Failure -> return found
            ProviderResult.Unsupported -> return ProviderResult.Unsupported
        }
        if (request.media.isFilm) return ProviderResult.Success(titleId)

        val season = request.season?.number ?: request.episode?.seasonNumber ?: DEFAULT_SEASON
        val number = request.episode?.number ?: return ProviderResult.Success(null)
        val url = server.url("Shows", titleId, "Episodes", query = listOf("season" to season.toString()))
        return when (val result = get(server, url)) {
            is ProviderResult.Success -> ProviderResult.Success(
                result.value.items().orEmpty()
                    .firstOrNull { it["IndexNumber"].int() == number && (it["ParentIndexNumber"].int() ?: season) == season }
                    ?.get("Id").text(),
            )
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    /** Matches by TMDB / IMDb id first (verified client-side), then by normalized title and year. */
    private suspend fun findByExternalIdOrTitle(server: JellyfinServer, media: Media): ProviderResult<String?> {
        val kind = if (media.isFilm) "Movie" else "Series"
        val providerIds = listOfNotNull(
            media.externalIds.tmdbId?.let { "tmdb.$it" },
            media.externalIds.imdbId?.let { "imdb.$it" },
        )
        for (providerId in providerIds) {
            val url = server.url(
                "Items",
                query = listOf(
                    "AnyProviderIdEquals" to providerId, "IncludeItemTypes" to kind, "Recursive" to "true",
                    "Fields" to "ProviderIds", "Limit" to "5",
                ),
            )
            when (val result = get(server, url)) {
                is ProviderResult.Success -> {
                    val match = result.value.items().orEmpty().firstOrNull { it.matchesExternalIds(media) }
                    if (match != null) return ProviderResult.Success(match["Id"].text())
                }
                is ProviderResult.Failure -> return result
                ProviderResult.Unsupported -> return ProviderResult.Unsupported
            }
        }
        val url = server.url(
            "Items",
            query = listOf(
                "searchTerm" to media.title, "IncludeItemTypes" to kind, "Recursive" to "true",
                "Fields" to "ProviderIds", "Limit" to "10",
            ),
        )
        return when (val result = get(server, url)) {
            is ProviderResult.Success -> {
                val wanted = (listOf(media.title) + media.alternativeTitles).map(::normalizeTitle).toSet()
                ProviderResult.Success(
                    result.value.items().orEmpty()
                        .firstOrNull { it.matchesTitle(wanted, media.releaseYear) }
                        ?.get("Id").text(),
                )
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    private fun JsonObject.matchesExternalIds(media: Media): Boolean {
        val ids = externalIds()
        return (media.externalIds.tmdbId != null && ids.tmdbId == media.externalIds.tmdbId) ||
            (media.externalIds.imdbId != null && ids.imdbId == media.externalIds.imdbId)
    }

    private fun JsonObject.matchesTitle(wanted: Set<String>, year: Int?): Boolean {
        val names = listOfNotNull(this["Name"].text(), this["OriginalTitle"].text()).map(::normalizeTitle)
        if (names.none { it in wanted }) return false
        val itemYear = this["ProductionYear"].int()
        return year == null || itemYear == null || kotlin.math.abs(itemYear - year) <= 1
    }

    /**
     * MediaSources via `POST /Items/{id}/PlaybackInfo`. If the server refuses it (no user bound to the
     * key), falls back to the `MediaSources` field of the item itself, which has the same shape.
     */
    private suspend fun loadMediaSources(server: JellyfinServer, itemId: String): ProviderResult<List<JsonObject>> {
        val playback = context.httpClient.fetchJson(
            server.postEmptyJson(server.url("Items", itemId, "PlaybackInfo")),
            context.json,
        )
        val root = when (playback) {
            is ProviderResult.Success -> playback.value
            is ProviderResult.Failure -> {
                if (playback.error is ProviderError.Network || playback.error is ProviderError.Timeout) return playback
                when (val fallback = get(server, server.url("Items", itemId, query = listOf("Fields" to "MediaSources,MediaStreams")))) {
                    is ProviderResult.Success -> fallback.value
                    is ProviderResult.Failure -> return fallback
                    ProviderResult.Unsupported -> return ProviderResult.Unsupported
                }
            }
            ProviderResult.Unsupported -> return ProviderResult.Unsupported
        }
        val sources = root.asObject()?.get("MediaSources").asArray()?.mapNotNull { it.asObject() }
            ?: return ProviderResult.Failure(ProviderError.Parsing())
        return ProviderResult.Success(sources)
    }

    // ---- seasons --------------------------------------------------------------------------------

    private suspend fun loadSeasons(server: JellyfinServer, seriesId: String): ProviderResult<List<Season>> =
        when (val result = get(server, server.url("Shows", seriesId, "Seasons", query = listOf("Fields" to "ItemCounts")))) {
            is ProviderResult.Success ->
                ProviderResult.Success(result.value.items().orEmpty().mapNotNull { seasonFrom(server, it) }.sortedBy { it.number })
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }

    /** The Jellyfin id of [season]; seasons coming from another provider are matched by number. */
    private suspend fun resolveSeasonId(server: JellyfinServer, seriesId: String, season: Season): String? {
        if (season.providerId == JELLYFIN_PROVIDER_ID && season.id.startsWith("$JELLYFIN_PROVIDER_ID:")) {
            return season.id.removePrefix("$JELLYFIN_PROVIDER_ID:")
        }
        return loadSeasons(server, seriesId).getOrEmpty().firstOrNull { it.number == season.number }
            ?.id?.removePrefix("$JELLYFIN_PROVIDER_ID:")
    }

    // ---- plumbing -------------------------------------------------------------------------------

    private suspend fun listItems(server: JellyfinServer, vararg query: Pair<String, String>): ProviderResult<List<Media>> =
        when (val result = get(server, server.url("Items", query = query.toList()))) {
            is ProviderResult.Success -> result.value.items()?.let { items ->
                ProviderResult.Success(items.mapNotNull { mediaFrom(server, it) })
            } ?: ProviderResult.Failure(ProviderError.Parsing())
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }

    private suspend fun get(server: JellyfinServer, url: HttpUrl): ProviderResult<JsonElement> =
        context.httpClient.fetchJson(server.get(url), context.json)

    /** Runs [block] with the configured server; Unsupported when unset, NotConfigured when the address is invalid. */
    private suspend fun <T> withServer(block: suspend (JellyfinServer) -> ProviderResult<T>): ProviderResult<T> {
        val rawUrl = context.config(JELLYFIN_PROVIDER_ID, "serverUrl")?.trim().orEmpty()
        val apiKey = context.config(JELLYFIN_PROVIDER_ID, "apiKey")?.trim().orEmpty()
        if (rawUrl.isEmpty() || apiKey.isEmpty()) return ProviderResult.Unsupported
        val base = JellyfinServer.normalize(rawUrl)
            ?: return ProviderResult.Failure(ProviderError.NotConfigured(AppStrings.get(R.string.jellyfin_bad_url)))
        return block(JellyfinServer(base, apiKey))
    }

    private fun <T> ProviderResult<List<T>>.getOrEmpty(): List<T> = (this as? ProviderResult.Success)?.value.orEmpty()

    private companion object {
        const val SEARCH_LIMIT = 40
        const val PAGE_SIZE = 30
        const val DEFAULT_SEASON = 1
    }
}
