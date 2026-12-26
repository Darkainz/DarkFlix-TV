package com.darkflix.tv.data.metadata

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Metadata may enrich presentation, but never establish catalog seasons or episodes.
 */
interface MetadataProvider {
    val sourceName: String
    suspend fun search(title: String): KitsuMetadata?
    suspend fun searchAll(title: String): List<KitsuMetadata> =
        listOfNotNull(search(title))

    suspend fun episodes(kitsuId: String): List<KitsuEpisodeMetadata> = emptyList()
}

class PlaceholderMetadataProvider : MetadataProvider {
    override val sourceName: String = "DemoMetadata (V1 Kitsu non active)"
    override suspend fun search(title: String): KitsuMetadata? = null
}

@Serializable
data class KitsuMetadata(
    val kitsuId: String,
    val title: String,
    val alternativeTitles: List<String>,
    val synopsis: String?,
    val genres: List<String>,
    val posterUrl: String? = null,
    val subtype: String? = null,
    val episodeCount: Int? = null,
    val releaseYear: Int? = null,
)

data class KitsuEpisodeMetadata(
    val number: Int,
    val thumbnailUrl: String?,
)

class KitsuMetadataProvider(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .build(),
) : MetadataProvider {
    override val sourceName: String = "Kitsu"

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private data class TimedSearchCache(
        val results: List<KitsuMetadata>,
        val expiresAt: Long,
    )

    private val searchCache = ConcurrentHashMap<String, TimedSearchCache>()
    private val searchRequests = ConcurrentHashMap<String, CompletableDeferred<List<KitsuMetadata>>>()
    private val episodeCache = ConcurrentHashMap<String, List<KitsuEpisodeMetadata>>()

    override suspend fun search(title: String): KitsuMetadata? =
        matchKitsuMetadata(title, searchAll(title))

    override suspend fun searchAll(title: String): List<KitsuMetadata> {
        if (title.isBlank()) return emptyList()
        val cacheKey = normalizeKitsuTitle(title)
        val now = System.currentTimeMillis()
        searchCache[cacheKey]?.let { cached ->
            if (cached.expiresAt > now) return cached.results
            searchCache.remove(cacheKey, cached)
        }

        val requestResult = CompletableDeferred<List<KitsuMetadata>>()
        val inFlight = searchRequests.putIfAbsent(cacheKey, requestResult)
        if (inFlight != null) return inFlight.await()

        try {
            val results = fetchSearchResults(title)
            val ttl = if (results.isEmpty()) EMPTY_SEARCH_CACHE_TTL_MS else SEARCH_CACHE_TTL_MS
            searchCache[cacheKey] = TimedSearchCache(results, System.currentTimeMillis() + ttl)
            requestResult.complete(results)
            return results
        } catch (cancelled: CancellationException) {
            requestResult.completeExceptionally(cancelled)
            throw cancelled
        } catch (error: Exception) {
            requestResult.completeExceptionally(error)
            throw error
        } finally {
            searchRequests.remove(cacheKey, requestResult)
        }
    }

    private suspend fun fetchSearchResults(title: String): List<KitsuMetadata> {
        val encoded = URLEncoder.encode(title.trim(), "UTF-8")
        val request = Request.Builder()
            .url("$KITSU_API/anime?filter%5Btext%5D=$encoded&page%5Blimit%5D=20")
            .header("Accept", "application/vnd.api+json")
            .header("Accept-Language", "fr-FR")
            .header("User-Agent", "DarkFlixTV/0.2")
            .build()

        return execute(request).use { response ->
            if (!response.isSuccessful) {
                throw IOException("Kitsu returned HTTP ${response.code}.")
            }
            val body = response.body?.string()
                ?.takeIf { it.isNotBlank() }
                ?: throw IOException("Kitsu returned an empty search response.")
            json.decodeFromString<KitsuPage>(body).data.map { item ->
                item.toMetadata()
            }
        }
    }

    private suspend fun execute(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        continuation.resume(response) { _, cancelledResponse, _ ->
                            cancelledResponse.close()
                        }
                    }
                },
            )
        }

    override suspend fun episodes(kitsuId: String): List<KitsuEpisodeMetadata> {
        if (!kitsuId.matches(Regex("\\d+"))) return emptyList()
        episodeCache[kitsuId]?.let { return it }

        val request = Request.Builder()
            .url("$KITSU_API/anime/$kitsuId/episodes?page%5Blimit%5D=100")
            .header("Accept", "application/vnd.api+json")
            .header("User-Agent", "DarkFlixTV/0.2")
            .build()
        val results: List<KitsuEpisodeMetadata>? = withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val body = response.body?.string().orEmpty()
                    if (body.isBlank()) return@withContext null
                    json.decodeFromString<KitsuEpisodePage>(body).data.mapNotNull { item ->
                        val number = item.attributes.number ?: return@mapNotNull null
                        KitsuEpisodeMetadata(
                            number = number,
                            thumbnailUrl = (
                                item.attributes.thumbnail?.large
                                    ?: item.attributes.thumbnail?.original
                                )
                                ?.takeIf { it.startsWith("https://") },
                        )
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            }
        }
        // A failed request is not cached: the next call retries instead of staying empty forever.
        if (results == null) return emptyList()
        episodeCache[kitsuId] = results
        return results
    }

    private fun KitsuAnime.toMetadata(): KitsuMetadata {
        val canonicalTitle = attributes.canonicalTitle
            ?.takeIf { it.isNotBlank() }
            ?: attributes.titles?.values?.firstOrNull { !it.isNullOrBlank() }
            .orEmpty()
        val titles = buildList {
            canonicalTitle.takeIf { it.isNotBlank() }?.let(::add)
            attributes.titles?.values?.forEach { if (!it.isNullOrBlank()) add(it) }
            attributes.abbreviatedTitles?.forEach { if (!it.isNullOrBlank()) add(it) }
        }.distinct()
        return KitsuMetadata(
            kitsuId = id,
            title = canonicalTitle,
            alternativeTitles = titles.filterNot {
                it.equals(canonicalTitle, ignoreCase = true)
            },
            synopsis = attributes.synopsis?.trim()?.takeIf { it.isNotEmpty() },
            genres = emptyList(),
            posterUrl = attributes.posterImage?.large
                ?: attributes.posterImage?.original,
            subtype = attributes.subtype,
            episodeCount = attributes.episodeCount,
            releaseYear = attributes.startDate?.take(4)?.toIntOrNull(),
        )
    }

    private companion object {
        const val KITSU_API = "https://kitsu.io/api/edge"
        const val SEARCH_CACHE_TTL_MS = 6L * 60L * 60L * 1000L
        const val EMPTY_SEARCH_CACHE_TTL_MS = 2L * 60L * 1000L
    }
}

internal data class KitsuTitleMatch(
    val metadata: KitsuMetadata,
    val score: Int,
)

internal fun rankKitsuMetadata(
    title: String,
    candidates: List<KitsuMetadata>,
): List<KitsuTitleMatch> {
    val query = normalizeKitsuTitle(title)
    if (query.isBlank()) return emptyList()
    return candidates.mapNotNull { candidate ->
        val score = (listOf(candidate.title) + candidate.alternativeTitles)
            .maxOfOrNull { scoreKitsuTitle(query, normalizeKitsuTitle(it)) }
            ?: 0
        if (score < MIN_KITSU_MATCH_SCORE) null else KitsuTitleMatch(candidate, score)
    }.distinctBy { it.metadata.kitsuId }
        .sortedWith(
            // Scores are compared by tens: a series that begins with the typed words (86) must not fall behind a
            // film whose alternative title merely contains them (88), or the main series drops out of the shortlist.
            compareByDescending<KitsuTitleMatch> { it.score / 10 }
                .thenByDescending { it.metadata.subtype.equals("TV", ignoreCase = true) }
                .thenByDescending { it.score }
                .thenByDescending { it.metadata.episodeCount ?: 0 }
                .thenByDescending { it.metadata.releaseYear ?: 0 },
        )
}

internal fun matchKitsuMetadata(
    title: String,
    candidates: List<KitsuMetadata>,
): KitsuMetadata? = rankKitsuMetadata(title, candidates).firstOrNull()?.metadata

internal fun matchKitsuSeasonMetadata(
    animeTitle: String,
    seasonNumber: Int?,
    seasonTitle: String,
    contentType: String,
    candidates: List<KitsuMetadata>,
    directSeasonSearch: Boolean = false,
): KitsuMetadata? {
    val baseTitle = normalizeKitsuTitle(animeTitle)
    val baseWords = baseTitle.split(" ").filter { it.length > 1 }.toSet()
    if (baseWords.isEmpty()) return null

    val relevant = candidates.filter { candidate ->
        val candidateTitles = listOf(candidate.title) + candidate.alternativeTitles
        candidateTitles.any { candidateTitle ->
            val words = normalizeKitsuTitle(candidateTitle).split(" ").toSet()
            words.containsAll(baseWords)
        }
    }
    if (contentType == "Film") {
        val filmNumber = Regex("\\d+").find(seasonTitle)?.value
        val films = relevant.filter { it.subtype.equals("movie", ignoreCase = true) }
        if (filmNumber != null) {
            val exactNumber = films.filter { candidate ->
                (listOf(candidate.title) + candidate.alternativeTitles)
                    .any { Regex("""\b${Regex.escape(filmNumber)}\b""").containsMatchIn(it) }
            }
            return matchKitsuMetadata("$animeTitle $filmNumber", exactNumber)
        }
        if (directSeasonSearch && films.size == 1) return films.single()
        return matchKitsuMetadata("$animeTitle $seasonTitle", films)
    }

    val requestedSeason = seasonNumber ?: return null
    val series = relevant.filter {
        it.subtype.equals("TV", ignoreCase = true) ||
            it.subtype.equals("ONA", ignoreCase = true)
    }
    val numberedMatches = series.filter { candidate ->
        candidateSeasonNumber(candidate) == requestedSeason
    }
    if (numberedMatches.isNotEmpty()) {
        return matchKitsuMetadata(animeTitle, numberedMatches)
    }
    if (requestedSeason == 1) {
        return matchKitsuMetadata(
            animeTitle,
            series.filter { candidate ->
                candidateSeasonNumber(candidate) == null &&
                    (listOf(candidate.title) + candidate.alternativeTitles)
                        .any { normalizeKitsuTitle(it) == baseTitle }
            },
        )
    }
    if (directSeasonSearch && series.size == 1) return series.single()
    return null
}

internal fun normalizeKitsuTitle(value: String): String =
    normalizeAnimeTitle(value)

internal fun normalizeAnimeTitle(value: String): String {
    val decomposed = java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKD)
    val normalized = StringBuilder()
    var previousCharacterWasLatin = false
    var index = 0
    while (index < decomposed.length) {
        val codePoint = decomposed.codePointAt(index)
        val category = Character.getType(codePoint)
        val isMark = category == Character.NON_SPACING_MARK.toInt() ||
            category == Character.COMBINING_SPACING_MARK.toInt() ||
            category == Character.ENCLOSING_MARK.toInt()
        when {
            isMark && !previousCharacterWasLatin ->
                normalized.appendCodePoint(codePoint)
            isMark -> Unit
            Character.isLetterOrDigit(codePoint) -> {
                normalized.appendCodePoint(codePoint)
                previousCharacterWasLatin = isLatinLetter(codePoint)
            }
            normalized.isNotEmpty() && normalized.last() != ' ' -> {
                normalized.append(' ')
                previousCharacterWasLatin = false
            }
        }
        index += Character.charCount(codePoint)
    }
    return normalized.toString().trim().lowercase(Locale.ROOT).replace("ß", "ss")
}

private fun isLatinLetter(codePoint: Int): Boolean =
    codePoint in 0x0041..0x005A ||
        codePoint in 0x0061..0x007A ||
        codePoint in 0x00C0..0x024F ||
        codePoint in 0x0250..0x02AF ||
        codePoint in 0x1D00..0x1DBF ||
        codePoint in 0x1E00..0x1EFF ||
        codePoint in 0x2C60..0x2C7F ||
        codePoint in 0xA720..0xA7FF ||
        codePoint in 0xAB30..0xAB6F ||
        codePoint in 0x10780..0x107BF ||
        codePoint in 0x1DF00..0x1DFFF

internal fun scoreAnimeTitle(query: String, candidate: String): Int {
    val normalizedQuery = normalizeAnimeTitle(query)
    val normalizedCandidate = normalizeAnimeTitle(candidate)
    if (normalizedQuery.isBlank() || normalizedCandidate.isBlank()) return 0
    if (normalizedQuery == normalizedCandidate) return 100
    if (normalizedQuery.length >= 4 &&
        (normalizedCandidate.startsWith("$normalizedQuery ") ||
            normalizedQuery.startsWith("$normalizedCandidate "))
    ) {
        return 86
    }

    val queryWords = normalizedQuery.split(' ').filter(String::isNotBlank).toSet()
    val candidateWords = normalizedCandidate.split(' ').filter(String::isNotBlank).toSet()
    if (normalizedQuery.length >= 4 &&
        queryWords.all { queryWord ->
            queryWord.length >= 2 && candidateWords.any { it.startsWith(queryWord) }
        }
    ) {
        return 88
    }
    val commonWords = queryWords.intersect(candidateWords).size
    if (commonWords > 0) {
        val coverage = commonWords.toFloat() / minOf(queryWords.size, candidateWords.size)
        val containment = commonWords.toFloat() / maxOf(queryWords.size, candidateWords.size)
        if (coverage == 1f && minOf(queryWords.size, candidateWords.size) >= 2) return 78
        if (containment >= 0.6f) return (55 + containment * 20).toInt()
    }

    val distance = levenshteinDistance(normalizedQuery, normalizedCandidate)
    val similarity = 1f - distance.toFloat() / maxOf(normalizedQuery.length, normalizedCandidate.length)
    return if (similarity >= 0.72f) (similarity * 75).toInt() else 0
}

private fun scoreKitsuTitle(query: String, candidate: String): Int {
    if (query == candidate) return 100
    return scoreAnimeTitle(query, candidate)
}

private fun levenshteinDistance(left: String, right: String): Int {
    if (left.isEmpty()) return right.length
    if (right.isEmpty()) return left.length
    var previous = IntArray(right.length + 1) { it }
    for (leftIndex in left.indices) {
        val current = IntArray(right.length + 1)
        current[0] = leftIndex + 1
        for (rightIndex in right.indices) {
            val substitutionCost = if (left[leftIndex] == right[rightIndex]) 0 else 1
            current[rightIndex + 1] = minOf(
                current[rightIndex] + 1,
                previous[rightIndex + 1] + 1,
                previous[rightIndex] + substitutionCost,
            )
        }
        previous = current
    }
    return previous.last()
}

private const val MIN_KITSU_MATCH_SCORE = 45

private fun candidateSeasonNumber(candidate: KitsuMetadata): Int? =
    Regex(
        """(?:season|saison)\s*(\d+)|(\d+)(?:st|nd|rd|th)\s+season|\bs(\d+)\b""",
        RegexOption.IGNORE_CASE,
    ).find(candidate.title)
        ?.groupValues
        ?.drop(1)
        ?.firstOrNull { it.isNotBlank() }
        ?.toIntOrNull()

@Serializable
internal data class KitsuPage(
    val data: List<KitsuAnime> = emptyList(),
)

@Serializable
internal data class KitsuAnime(
    val id: String,
    val attributes: KitsuAttributes,
)

@Serializable
internal data class KitsuAttributes(
    @SerialName("canonicalTitle") val canonicalTitle: String? = null,
    // Kitsu sends null for a language it has no title in ("ja_jp": null): one null must not fail the page.
    @SerialName("titles") val titles: Map<String, String?>? = null,
    @SerialName("abbreviatedTitles") val abbreviatedTitles: List<String?>? = null,
    val synopsis: String? = null,
    val subtype: String? = null,
    @SerialName("episodeCount") val episodeCount: Int? = null,
    @SerialName("posterImage") val posterImage: KitsuImage? = null,
    @SerialName("startDate") val startDate: String? = null,
)

@Serializable
internal data class KitsuImage(
    val large: String? = null,
    val original: String? = null,
)

@Serializable
internal data class KitsuEpisodePage(
    val data: List<KitsuEpisode> = emptyList(),
)

@Serializable
internal data class KitsuEpisode(
    val attributes: KitsuEpisodeAttributes,
)

@Serializable
internal data class KitsuEpisodeAttributes(
    val number: Int? = null,
    val thumbnail: KitsuImage? = null,
)
