package com.darkflix.tv.providers.cinemeta

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Minimal client of the public Cinemeta add-on (no key). Answers are cached in [ProviderCache]; a path
 * already being fetched is not fetched twice (callers share the running request), and at most
 * [maxParallelRequests] requests run at once. Every expected failure becomes a [ProviderResult.Failure].
 */
internal class CinemetaApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val cache: ProviderCache,
    private val baseUrl: String,
    maxParallelRequests: Int = MAX_PARALLEL_REQUESTS,
) {
    private val permits = Semaphore(maxParallelRequests)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<ProviderResult<String>>>()

    /** GET `baseUrl/segments…` decoded with [serializer]. Segments are URL-encoded here. */
    suspend fun <T> get(segments: List<String>, ttlMillis: Long, serializer: KSerializer<T>): ProviderResult<T> {
        val path = segments.joinToString("/")
        val key = CACHE_PREFIX + path
        cache.get(key)?.let { cached -> decode(cached, serializer)?.let { return ProviderResult.Success(it) } }
        val body = when (val fetched = fetchShared(path, segments)) {
            is ProviderResult.Success -> fetched.value
            is ProviderResult.Failure -> return fetched
            ProviderResult.Unsupported -> return ProviderResult.Unsupported
        }
        val value = decode(body, serializer)
            ?: return ProviderResult.Failure(ProviderError.Parsing(AppStrings.get(Texts.cinemeta_unreadable)))
        cache.put(key, body, ttlMillis)
        return ProviderResult.Success(value)
    }

    /** One request per path at a time: a second caller waits for the first one's answer. */
    private suspend fun fetchShared(path: String, segments: List<String>): ProviderResult<String> {
        val mine = CompletableDeferred<ProviderResult<String>>()
        val running = inFlight.putIfAbsent(path, mine)
        if (running != null) return running.await()
        try {
            val result = permits.withPermit { fetch(segments) }
            mine.complete(result)
            return result
        } catch (cancelled: CancellationException) {
            // The callers sharing this request were not cancelled themselves: they get a failure instead.
            mine.complete(ProviderResult.Failure(ProviderError.Timeout()))
            throw cancelled
        } finally {
            inFlight.remove(path, mine)
        }
    }

    private suspend fun fetch(segments: List<String>): ProviderResult<String> = withContext(Dispatchers.IO) {
        try {
            val url = baseUrl.toHttpUrl().newBuilder().apply { segments.forEach(::addPathSegment) }.build()
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", USER_AGENT)
                .build()
            client.newCall(request).await().use { response ->
                when {
                    response.isSuccessful -> ProviderResult.Success(response.body?.string().orEmpty())
                    response.code == 404 -> ProviderResult.Failure(ProviderError.NotFound())
                    else -> ProviderResult.Failure(ProviderError.Http(response.code))
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SocketTimeoutException) {
            ProviderResult.Failure(ProviderError.Timeout())
        } catch (_: IOException) {
            ProviderResult.Failure(ProviderError.Network())
        } catch (_: IllegalArgumentException) {
            ProviderResult.Failure(ProviderError.Unknown("Adresse Cinemeta invalide."))
        }
    }

    private fun <T> decode(body: String, serializer: KSerializer<T>): T? =
        try {
            json.decodeFromString(serializer, body)
        } catch (_: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException.
            null
        }

    companion object {
        const val CACHE_PREFIX = "cinemeta:v1:"
        const val MAX_PARALLEL_REQUESTS = 4
        const val USER_AGENT = "DarkFlixTV (https://github.com/Darkainz/DarkFlix-TV)"
    }
}

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    enqueue(object : Callback {
        override fun onResponse(call: Call, response: Response) {
            cont.resume(response) { _, value, _ -> value.close() }
        }

        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCancelled) cont.resumeWithException(e)
        }
    })
    cont.invokeOnCancellation { cancel() }
}
