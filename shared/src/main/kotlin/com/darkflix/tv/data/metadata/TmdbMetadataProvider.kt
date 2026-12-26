package com.darkflix.tv.data.metadata

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class TmdbMetadataProvider(
    /** Read on every call, so a token entered or removed in Settings applies without a restart. */
    private val tokenSource: () -> String?,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
    /** TMDB languages to try, preferred first (the app language, then English). Read on every call. */
    private val languages: () -> List<String> = { TMDB_SEARCH_LANGUAGES },
) {
    constructor(accessToken: String, client: OkHttpClient) : this({ accessToken }, client)

    private val json = Json { ignoreUnknownKeys = true }
    private val bearerToken: String get() = tokenSource().orEmpty().trim()
    private val showIdCache = ConcurrentHashMap<String, Long>()
    private val seasonImageCache = ConcurrentHashMap<String, Map<Int, String>>()

    suspend fun episodeThumbnails(
        title: String,
        alternativeTitles: List<String>,
        seasonNumber: Int,
    ): Map<Int, String> {
        if (bearerToken.isBlank() || title.isBlank() || seasonNumber < 0) return emptyMap()
        val order = languages()
        val cacheKey = "${order.firstOrNull()}:${normalizeKitsuTitle(title)}:$seasonNumber"
        seasonImageCache[cacheKey]?.let { return it }

        val showId = findShowId(title, alternativeTitles) ?: return emptyMap()
        // App language first, English as a fallback: stills are often only filled in one language.
        var result = emptyMap<Int, String>()
        for (language in order) {
            val body = request("$TMDB_API_ROOT/tv/$showId/season/$seasonNumber?language=$language")
                ?: continue
            result = try {
                parseTmdbEpisodeImages(body)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SerializationException) {
                emptyMap()
            }
            if (result.isNotEmpty()) break
        }
        seasonImageCache[cacheKey] = result
        return result
    }

    private suspend fun findShowId(title: String, alternativeTitles: List<String>): Long? {
        val cacheKey = normalizeKitsuTitle(title)
        showIdCache[cacheKey]?.let { return it }
        val expectedTitles = (listOf(title) + alternativeTitles)
            .map(::normalizeKitsuTitle)
            .filter(String::isNotBlank)
            .toSet()
        if (expectedTitles.isEmpty()) return null

        for (query in (listOf(title) + alternativeTitles).distinct()) {
            val encoded = URLEncoder.encode(query, "UTF-8")
            for (language in languages()) {
                val body = request("$TMDB_API_ROOT/search/tv?query=$encoded&language=$language")
                    ?: continue
                val page = try {
                    json.decodeFromString<TmdbSearchPage>(body)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: SerializationException) {
                    continue
                }
                val match = matchTmdbTvShow(expectedTitles, page.results)
                if (match != null) {
                    showIdCache[cacheKey] = match.id
                    return match.id
                }
            }
        }
        return null
    }

    private suspend fun request(url: String): String? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("Authorization", "Bearer $bearerToken")
            .header("User-Agent", "DarkFlixTV/0.2")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                response.body?.string()?.takeIf(String::isNotBlank)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            currentCoroutineContext().ensureActive()
            null
        }
    }
}

internal fun matchTmdbTvShow(
    expectedTitles: Set<String>,
    candidates: List<TmdbTvShow>,
): TmdbTvShow? = candidates.firstOrNull { candidate ->
    listOfNotNull(candidate.name, candidate.originalName)
        .any { normalizeKitsuTitle(it) in expectedTitles }
}

internal fun parseTmdbEpisodeImages(json: String): Map<Int, String> {
    val season = TMDB_JSON.decodeFromString<TmdbSeasonDetails>(json)
    return season.episodes.mapNotNull { episode ->
        val number = episode.episodeNumber ?: return@mapNotNull null
        val path = episode.stillPath
            ?.takeIf { it.matches(TMDB_IMAGE_PATH) }
            ?: return@mapNotNull null
        number to "$TMDB_IMAGE_BASE$path"
    }.toMap()
}

@Serializable
internal data class TmdbSearchPage(
    val results: List<TmdbTvShow> = emptyList(),
)

@Serializable
internal data class TmdbTvShow(
    val id: Long,
    val name: String? = null,
    @SerialName("original_name") val originalName: String? = null,
)

@Serializable
internal data class TmdbSeasonDetails(
    val episodes: List<TmdbEpisode> = emptyList(),
)

@Serializable
internal data class TmdbEpisode(
    @SerialName("episode_number") val episodeNumber: Int? = null,
    @SerialName("still_path") val stillPath: String? = null,
)

private const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p/w500"
private val TMDB_IMAGE_PATH =
    Regex("""/[A-Za-z0-9_-]+\.(?:jpg|jpeg|png|webp)""", RegexOption.IGNORE_CASE)

private val TMDB_SEARCH_LANGUAGES = listOf("fr-FR", "en-US")
private const val TMDB_API_ROOT = "https://api.themoviedb.org/3"
private val TMDB_JSON = Json { ignoreUnknownKeys = true }
