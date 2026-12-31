package com.darkflix.tv.download

import com.darkflix.tv.playback.SkipKind
import com.darkflix.tv.playback.SkipTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/** Fetches the intro/outro skip intervals of an anime episode by its MyAnimeList id. */
fun interface SkipTimesSource {
    suspend fun fetch(malId: String, episode: Int): List<SkipTime>

    companion object {
        /** No lookup: offline anime episodes keep no skip times. */
        val None = SkipTimesSource { _, _ -> emptyList() }
    }
}

/**
 * AniSkip client (`api.aniskip.com/v2`). Best effort only: any failure or missing answer returns an
 * empty list, so saving subtitles or a download never depends on it, and the answer is stored with the
 * download payload to be used offline later.
 */
class AniSkipClient(
    httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
) : SkipTimesSource {
    private val client = httpClient.newBuilder()
        .cache(null)
        .callTimeout(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .connectTimeout(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .readTimeout(TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun fetch(malId: String, episode: Int): List<SkipTime> {
        if (malId.isBlank() || !malId.all(Char::isDigit) || episode <= 0) return emptyList()
        return withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder().url(url(malId, episode)).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use emptyList()
                    val body = response.body?.string() ?: return@use emptyList()
                    parse(json, body)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                emptyList()
            }
        }
    }

    internal fun url(malId: String, episode: Int): String =
        "$BASE_URL/skip-times/$malId/$episode?types%5B%5D=op&types%5B%5D=ed&types%5B%5D=mixed-op&types%5B%5D=mixed-ed"

    companion object {
        const val BASE_URL = "https://api.aniskip.com/v2"
        const val TIMEOUT_MILLIS = 6_000L

        /** Converts an AniSkip JSON answer (times in seconds) into sorted, valid millisecond intervals. */
        fun parse(json: Json, body: String): List<SkipTime> {
            val response = try {
                json.decodeFromString(AniSkipResponse.serializer(), body)
            } catch (_: Exception) {
                return emptyList()
            }
            if (!response.found) return emptyList()
            return response.results.mapNotNull { result ->
                val start = (result.interval.startTime * 1000.0).roundToLong()
                val end = (result.interval.endTime * 1000.0).roundToLong()
                val kind = when (result.skipType.lowercase()) {
                    "op", "mixed-op" -> SkipKind.INTRO
                    "ed", "mixed-ed" -> SkipKind.OUTRO
                    else -> null
                } ?: return@mapNotNull null
                SkipTime(startMs = start, endMs = end, kind = kind).takeIf { it.isValid }
            }.sortedBy { it.startMs }
        }
    }
}

@Serializable
private data class AniSkipResponse(
    val found: Boolean = false,
    val results: List<AniSkipResult> = emptyList(),
)

@Serializable
private data class AniSkipResult(
    val interval: AniSkipInterval = AniSkipInterval(),
    val skipType: String = "",
)

@Serializable
private data class AniSkipInterval(
    val startTime: Double = 0.0,
    val endTime: Double = 0.0,
)
