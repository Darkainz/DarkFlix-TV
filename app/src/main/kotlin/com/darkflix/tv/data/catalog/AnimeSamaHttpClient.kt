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

class AnimeSamaHttpClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build(),
) {
    private val mutex = Mutex()
    private val lastRequestAt = AtomicLong(0L)

    suspend fun get(url: String): String? = mutex.withLock {
        awaitRateLimit()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", "DarkFlixTV/0.2 (prototype Android TV)")
            .build()

        execute(request).use { response ->
            responseBody(response)
        }
    }

    suspend fun postForm(url: String, fields: Map<String, String>): String? = mutex.withLock {
        awaitRateLimit()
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

    private suspend fun awaitRateLimit() {
        val remaining = 3_000L - (System.currentTimeMillis() - lastRequestAt.get())
        if (remaining > 0L) delay(remaining)
        lastRequestAt.set(System.currentTimeMillis())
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
