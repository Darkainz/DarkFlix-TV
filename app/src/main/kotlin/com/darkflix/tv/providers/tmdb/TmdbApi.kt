package com.darkflix.tv.providers.tmdb

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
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
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Minimal TMDB v3 client: authenticated GET, JSON decoding, cache, and mapping of every expected
 * failure to a [ProviderResult.Failure]. Query strings, tokens and bodies are never logged.
 */
internal class TmdbApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val cache: ProviderCache,
    private val baseUrl: String,
) {
    suspend fun <T> get(
        path: String,
        params: Map<String, String>,
        token: String,
        ttlMillis: Long,
        serializer: KSerializer<T>,
    ): ProviderResult<T> {
        val key = cacheKey(path, params)
        cache.get(key)?.let { cached -> decode(cached, serializer)?.let { return ProviderResult.Success(it) } }
        val body = when (val fetched = fetch(path, params, token)) {
            is ProviderResult.Success -> fetched.value
            is ProviderResult.Failure -> return fetched
            ProviderResult.Unsupported -> return ProviderResult.Unsupported
        }
        val value = decode(body, serializer)
            ?: return ProviderResult.Failure(ProviderError.Parsing(AppStrings.get(Texts.tmdb_unreadable)))
        cache.put(key, body, ttlMillis)
        return ProviderResult.Success(value)
    }

    private fun <T> decode(body: String, serializer: KSerializer<T>): T? =
        try {
            json.decodeFromString(serializer, body)
        } catch (_: IllegalArgumentException) {
            // SerializationException is an IllegalArgumentException.
            null
        }

    private suspend fun fetch(path: String, params: Map<String, String>, token: String): ProviderResult<String> =
        withContext(Dispatchers.IO) {
            try {
                val url = baseUrl.toHttpUrl().newBuilder().apply {
                    path.trim('/').split('/').forEach(::addPathSegment)
                    params.forEach { (k, v) -> addQueryParameter(k, v) }
                }.build()
                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .header("Accept", "application/json")
                    .build()
                client.newCall(request).await().use { response ->
                    when {
                        response.isSuccessful -> ProviderResult.Success(response.body?.string().orEmpty())
                        response.code == 401 || response.code == 403 ->
                            ProviderResult.Failure(ProviderError.Unauthorized())
                        response.code == 404 -> ProviderResult.Failure(ProviderError.NotFound())
                        else -> ProviderResult.Failure(ProviderError.Http(response.code))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: SocketTimeoutException) {
                ProviderResult.Failure(ProviderError.Timeout())
            } catch (_: IOException) {
                ProviderResult.Failure(ProviderError.Network())
            } catch (_: IllegalArgumentException) {
                ProviderResult.Failure(ProviderError.Unknown("Adresse TMDB invalide."))
            }
        }

    private fun cacheKey(path: String, params: Map<String, String>): String =
        "$CACHE_PREFIX${path.trim('/')}?" + params.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }

    companion object {
        const val CACHE_PREFIX = "tmdb:v2:"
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
