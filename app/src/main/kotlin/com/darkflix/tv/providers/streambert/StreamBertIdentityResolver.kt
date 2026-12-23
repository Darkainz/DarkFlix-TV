package com.darkflix.tv.providers.streambert

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.domain.model.tmdbEpisodeOf
import com.darkflix.tv.domain.model.tmdbSeasonOf
import com.darkflix.tv.provider.ProviderContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.Normalizer

class StreamBertIdentityResolver internal constructor(
    private val context: ProviderContext,
    private val endpoints: StreamBertEndpoints = StreamBertEndpoints(),
) {
    private val client: OkHttpClient get() = context.httpClient
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun resolve(
        media: Media,
        season: Season? = null,
        episodeNumber: Int? = null,
    ): StreamBertIdentity {
        val kind = resolveStreamBertMediaKind(media.type, media.isFilm, season?.contentType)
        var tmdbId = knownTmdbId(media)
        val imdbId = knownImdbId(media)
        var resolvedImdbId = imdbId
        val token = context.config(StreamBertProvider.PROVIDER_ID, StreamBertProvider.TMDB_TOKEN_KEY)
            ?.trim()?.takeIf(String::isNotEmpty)

        if (tmdbId == null && token != null) {
            tmdbId = searchTmdbId(media, kind, token)
        }
        if (resolvedImdbId == null && tmdbId != null && token != null) {
            resolvedImdbId = fetchImdbId(tmdbId, kind, token)
        }

        val kinopoiskId = knownKinopoiskId(media)
            ?: if (kind == StreamBertMediaKind.MOVIE && (tmdbId != null || resolvedImdbId != null)) {
                findKinopoiskId(tmdbId, resolvedImdbId)
            } else {
                null
            }
        val anilistId = knownAniListId(media)
            ?: if (kind == StreamBertMediaKind.ANIME) findAniListId(media) else null

        return StreamBertIdentity(
            type = kind,
            tmdbId = tmdbId,
            imdbId = resolvedImdbId,
            kinopoiskId = kinopoiskId,
            anilistId = anilistId,
            // Routes by TMDB id number seasons and episodes as TMDB does, which an anime catalogue's may not.
            season = season.tmdbSeasonOf(episodeNumber)?.takeIf { it > 0 },
            episode = season.tmdbEpisodeOf(episodeNumber)?.takeIf { it > 0 },
            animeEpisode = episodeNumber?.takeIf { it > 0 },
            language = if (season?.language?.startsWith("VF", ignoreCase = true) == true) "dub" else "sub",
        )
    }

    private suspend fun searchTmdbId(media: Media, kind: StreamBertMediaKind, token: String): Long? {
        val titles = (listOf(media.title) + media.alternativeTitles)
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .take(5)
        val expectedTitles = titles.map(::normalizeTitle).toSet()
        val candidates = titles.flatMap { title ->
            val params = buildMap {
                put("query", title)
                put("include_adult", "false")
                media.releaseYear?.takeIf { it > 0 }?.let {
                    put(if (kind == StreamBertMediaKind.MOVIE) "year" else "first_air_date_year", it.toString())
                }
            }
            val path = if (kind == StreamBertMediaKind.MOVIE) "search/movie" else "search/tv"
            getTmdb("$path?${params.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }}", path, params, token)
                ?.results.orEmpty()
        }
        val exactMatches = candidates.filter { candidate ->
            listOfNotNull(candidate.title, candidate.originalTitle, candidate.name, candidate.originalName)
                .any { normalizeTitle(it) in expectedTitles }
        }
        val yearMatches = media.releaseYear?.takeIf { it > 0 }?.let { year ->
            exactMatches.filter { candidate ->
                val date = if (kind == StreamBertMediaKind.MOVIE) candidate.releaseDate else candidate.firstAirDate
                date?.take(4)?.toIntOrNull() == year
            }
        }.orEmpty()
        return (yearMatches.ifEmpty { exactMatches })
            .map { it.id }
            .filter { it > 0 }
            .distinct()
            .singleOrNull()
    }

    private suspend fun fetchImdbId(tmdbId: Long, kind: StreamBertMediaKind, token: String): String? {
        val type = if (kind == StreamBertMediaKind.MOVIE) "movie" else "tv"
        val path = "$type/$tmdbId/external_ids"
        return getTmdb(path, path, emptyMap(), token)?.imdbId?.validImdb()
    }

    private suspend fun getTmdb(
        cacheLabel: String,
        path: String,
        params: Map<String, String>,
        token: String,
    ): TmdbLookup? {
        val cacheKey = "streambert:tmdb:v1:$cacheLabel"
        context.cache.get(cacheKey)?.let { cached ->
            return decodeOrNull<TmdbLookup>(cached)
        }
        val url = runCatching {
            endpoints.tmdbBaseUrl.toHttpUrl().newBuilder().apply {
                path.trim('/').split('/').filter(String::isNotEmpty).forEach(::addPathSegment)
                params.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
        }.getOrNull() ?: return null
        val body = execute(
            Request.Builder().url(url)
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .build(),
        ) ?: return null
        context.cache.put(cacheKey, body, IDENTITY_CACHE_TTL)
        return decodeOrNull<TmdbLookup>(body)
    }

    private suspend fun findAniListId(media: Media): Long? {
        val titles = (listOf(media.title) + media.alternativeTitles)
            .map(String::trim)
            .filter(String::isNotBlank)
            .distinct()
            .take(5)
        if (titles.isEmpty()) return null
        val cacheKey = "streambert:anilist:v1:${titles.map(::normalizeTitle).sorted().joinToString("|")}:${media.releaseYear ?: 0}"
        context.cache.get(cacheKey)?.let { return it.toLongOrNull()?.takeIf { id -> id > 0 } }
        val candidates = titles.flatMap { title ->
            val payload = buildJsonObject {
                put("query", ANILIST_SEARCH_QUERY)
                put("variables", buildJsonObject { put("search", title) })
            }
            val request = Request.Builder()
                .url(endpoints.aniListUrl)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("User-Agent", "DarkFlix-TV/1.0")
                .build()
            execute(request)?.let(::decodeAniList)?.data?.page?.media.orEmpty()
        }
        val expected = titles.map(::normalizeTitle).toSet()
        val exactMatches = candidates.filter { candidate ->
            (listOfNotNull(candidate.title.romaji, candidate.title.english, candidate.title.native) +
                candidate.synonyms)
                .any { normalizeTitle(it) in expected }
        }
        val yearMatches = media.releaseYear?.takeIf { it > 0 }?.let { year ->
            exactMatches.filter { it.seasonYear == year }
        }.orEmpty()
        val result = (yearMatches.ifEmpty { exactMatches })
            .map { it.id }
            .filter { it > 0 }
            .distinct()
            .singleOrNull() ?: return null
        context.cache.put(cacheKey, result.toString(), IDENTITY_CACHE_TTL)
        return result
    }

    private suspend fun findKinopoiskId(tmdbId: Long?, imdbId: String?): String? {
        if (tmdbId == null && imdbId == null) return null
        val cacheKey = "streambert:kinopoisk:v1:${tmdbId ?: 0}:${imdbId.orEmpty()}"
        context.cache.get(cacheKey)?.let { return it.takeIf(::isPositiveNumericId) }
        val id = tmdbId?.let { queryWikidata("P4947", it.toString()) }
            ?: imdbId?.validImdb()?.let { queryWikidata("P345", it) }
            ?: return null
        context.cache.put(cacheKey, id, IDENTITY_CACHE_TTL)
        return id
    }

    private suspend fun queryWikidata(property: String, value: String): String? {
        val query = """
            SELECT ?id WHERE {
              ?item wdt:$property "$value" .
              ?item wdt:P2603 ?id .
            } LIMIT 1
        """.trimIndent()
        val url = runCatching {
            endpoints.wikidataUrl.toHttpUrl().newBuilder()
                .addQueryParameter("format", "json")
                .addQueryParameter("query", query)
                .build()
        }.getOrNull() ?: return null
        val request = Request.Builder().url(url)
            .header("Accept", "application/sparql-results+json")
            .header("User-Agent", "DarkFlix-TV/1.0")
            .build()
        val body = execute(request) ?: return null
        return decodeOrNull<WikidataResult>(body)
            ?.results?.bindings?.firstNotNullOfOrNull { it.id.value.takeIf(::isPositiveNumericId) }
    }

    private suspend fun execute(request: Request): String? = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body?.string()?.takeIf(String::isNotBlank)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        }
    }

    private inline fun <reified T> decodeOrNull(body: String): T? = try {
        json.decodeFromString<T>(body)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun decodeAniList(body: String): AniListResponse? = decodeOrNull(body)

    private fun knownTmdbId(media: Media): Long? {
        val values = sequenceOf(
            media.externalIds.tmdbId,
            media.id.substringAfterLast(':', media.id).takeIf { media.id.startsWith("tmdb:") },
            media.sources.firstOrNull { it.providerId == "tmdb" }?.itemId?.substringAfter(':'),
        )
        return values.mapNotNull { it?.toLongOrNull()?.takeIf { id -> id > 0 } }.firstOrNull()
    }

    private fun knownImdbId(media: Media): String? = sequenceOf(
        media.externalIds.imdbId,
        media.id.takeIf { it.startsWith("imdb:") }?.substringAfter("imdb:"),
    ).mapNotNull { it?.validImdb() }.firstOrNull()

    private fun knownKinopoiskId(media: Media): String? = sequenceOf(
        media.id.takeIf { it.startsWith("kinopoisk:") }?.substringAfter("kinopoisk:"),
        media.sources.firstOrNull { it.providerId.equals("kinopoisk", ignoreCase = true) }?.itemId,
    ).firstNotNullOfOrNull { it?.takeIf(::isPositiveNumericId) }

    private fun knownAniListId(media: Media): Long? = sequenceOf(
        media.id.takeIf { it.startsWith("anilist:") }?.substringAfter("anilist:"),
        media.sources.firstOrNull { it.providerId.equals("anilist", ignoreCase = true) }?.itemId,
    ).mapNotNull { it?.toLongOrNull()?.takeIf { id -> id > 0 } }.firstOrNull()

    private fun String?.validImdb(): String? = this?.takeIf { IMDb_ID.matches(it) }

    private fun normalizeTitle(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase()
            .filter(Char::isLetterOrDigit)

    private fun isPositiveNumericId(value: String): Boolean =
        value.isNotEmpty() && value.all(Char::isDigit) && value.toLongOrNull()?.let { it > 0 } == true

    private companion object {
        const val IDENTITY_CACHE_TTL = 24 * 60 * 60 * 1000L
        const val ANILIST_SEARCH_QUERY =
            "query (${'$'}search: String) { Page(page: 1, perPage: 10) { media(search: ${'$'}search, type: ANIME) { id seasonYear title { romaji english native } synonyms } } }"
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val IMDb_ID = Regex("""tt\d+""")
    }
}

internal data class StreamBertEndpoints(
    val tmdbBaseUrl: String = "https://api.themoviedb.org/3",
    val aniListUrl: String = "https://graphql.anilist.co",
    val wikidataUrl: String = "https://query.wikidata.org/sparql",
)

@Serializable
internal data class TmdbLookup(
    val results: List<TmdbSearchResult> = emptyList(),
    @SerialName("imdb_id") val imdbId: String? = null,
)

@Serializable
internal data class TmdbSearchResult(
    val id: Long,
    val title: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    val name: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
)

@Serializable
internal data class AniListResponse(val data: AniListData? = null)

@Serializable
internal data class AniListData(@SerialName("Page") val page: AniListPage? = null)

@Serializable
internal data class AniListPage(val media: List<AniListMedia>? = null)

@Serializable
internal data class AniListMedia(
    val id: Long,
    @SerialName("seasonYear") val seasonYear: Int? = null,
    val title: AniListTitles,
    val synonyms: List<String> = emptyList(),
)

@Serializable
internal data class AniListTitles(
    val romaji: String? = null,
    val english: String? = null,
    val native: String? = null,
)

@Serializable
internal data class WikidataResult(val results: WikidataBindings)

@Serializable
internal data class WikidataBindings(val bindings: List<WikidataBinding> = emptyList())

@Serializable
internal data class WikidataBinding(val id: WikidataValue)

@Serializable
internal data class WikidataValue(val value: String)
