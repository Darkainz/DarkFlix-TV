package com.darkflix.tv.data.catalog

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.FormBody
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Serializes requests and spaces them by [minIntervalMillis]. One limiter must be shared by every
 * [AnimeSamaHttpClient] talking to the site, otherwise each client would enforce its own spacing.
 */
class AnimeSamaRateLimiter(
    private val minIntervalMillis: Long = 3_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val lastRequestAt = AtomicLong(0L)

    /** Runs [block] alone, after waiting out the spacing since the previous call. */
    suspend fun <T> serialized(block: suspend () -> T): T = mutex.withLock {
        val remaining = minIntervalMillis - (clock() - lastRequestAt.get())
        if (remaining > 0L) delay(remaining)
        try {
            block()
        } finally {
            lastRequestAt.set(clock())
        }
    }

    companion object {
        /** Process-wide limiter used unless a test injects its own. */
        val Shared = AnimeSamaRateLimiter()
    }
}

class AnimeSamaHttpClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
    private val limiter: AnimeSamaRateLimiter = AnimeSamaRateLimiter.Shared,
) {
    suspend fun get(url: String): String? = limiter.serialized {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "DarkFlixTV/0.2 (prototype Android TV)")
            .build()

        execute(request).use { response ->
            responseBody(response)
        }
    }

    suspend fun postForm(url: String, fields: Map<String, String>): String? = limiter.serialized {
        val form = FormBody.Builder().apply {
            fields.forEach { (key, value) -> add(key, value) }
        }.build()
        val request = Request.Builder()
            .url(url)
            .post(form)
            .header("Accept", "text/html,*/*")
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Origin", "https://anime-sama.tv")
            .header("Referer", "https://anime-sama.tv/")
            .header("User-Agent", "DarkFlixTV/0.2 (prototype Android TV)")
            .build()

        execute(request).use { response ->
            responseBody(response)
        }
    }

    private fun responseBody(response: Response): String {
        if (!response.isSuccessful) {
            throw AnimeSamaHttpException(response.code)
        }
        return response.body?.string()
            ?: throw java.io.IOException("Anime-Sama returned an empty response.")
    }

    private suspend fun execute(request: Request): Response =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: java.io.IOException) {
                        if (continuation.isActive) {
                            continuation.resumeWithException(e)
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        continuation.resume(response) { _, cancelledResponse, _ ->
                            cancelledResponse.close()
                        }
                    }
                },
            )
        }
}

internal class AnimeSamaHttpException(val statusCode: Int) :
    java.io.IOException("Anime-Sama returned HTTP $statusCode.")
