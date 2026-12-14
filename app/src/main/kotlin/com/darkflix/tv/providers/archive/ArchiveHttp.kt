package com.darkflix.tv.providers.archive

import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderResult
import java.io.IOException
import java.net.SocketTimeoutException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Runs [request] on the IO dispatcher and parses the body as JSON. Expected failures become
 * [ProviderResult.Failure]; cancellation aborts the in-flight call and propagates.
 * Never logs URLs or bodies.
 */
internal suspend fun OkHttpClient.fetchJson(request: Request, json: Json): ProviderResult<JsonElement> =
    withContext(Dispatchers.IO) {
        val call = newCall(request)
        val handle = coroutineContext[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) return@withContext ProviderResult.Failure(httpError(response.code))
                val body = response.body?.string().orEmpty()
                ProviderResult.Success(json.parseToJsonElement(body))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SocketTimeoutException) {
            coroutineContext.ensureActive()
            ProviderResult.Failure(ProviderError.Timeout())
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            ProviderResult.Failure(ProviderError.Network())
        } catch (e: SerializationException) {
            ProviderResult.Failure(ProviderError.Parsing())
        } catch (e: IllegalArgumentException) {
            ProviderResult.Failure(ProviderError.Parsing())
        } finally {
            handle?.dispose()
        }
    }

internal fun httpError(code: Int): ProviderError =
    if (code == 404) ProviderError.NotFound() else ProviderError.Http(code)
