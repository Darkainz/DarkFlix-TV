package com.darkflix.tv.data.catalog

import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.core.isPrivateOrLocalHost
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
import java.net.ProtocolException
import java.net.URI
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

/**
 * HTTP access to Anime-Sama. Two kinds of request, each with its own redirect policy:
 *
 * - [getCatalog] / [postForm]: the catalogue, official hosts only (see [normalizeAnimeSamaSiteUrl]). An
 *   official alias such as `anime-sama.org` is rewritten to the active host before the request is sent.
 * - [getReaderPage]: an embed page named by the site. HTTPS only, never a local or private host.
 *
 * Redirects are never followed blindly: every hop is checked by a network interceptor (see
 * [withRedirectPolicy]) and a hop outside the policy fails the request. [client] is only a template whose
 * redirect settings are overridden, so the setting it carries is irrelevant. All requests go through [limiter].
 */
class AnimeSamaHttpClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .dns(SafeDns())
        .build(),
    private val limiter: AnimeSamaRateLimiter = AnimeSamaRateLimiter.Shared,
) {
    private val catalogClient = client.withRedirectPolicy(::isAnimeSamaSiteUrl)

    /** Fetches a catalogue page (or `lien.php`). Throws [IllegalArgumentException] for a non-official URL. */
    suspend fun getCatalog(url: String): String? {
        val canonicalUrl = requireCatalogUrl(url)
        return limiter.serialized {
            val request = Request.Builder()
                .url(canonicalUrl)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("User-Agent", USER_AGENT)
                .build()
            execute(request, catalogClient).use(::responseBody)
        }
    }

    /**
     * Fetches an embed page. The host of [url] is the one the site pointed to, so it is the only non-official
     * host a redirect may stay on (subdomains included). Throws [IllegalArgumentException] unless [url] is an
     * HTTPS URL with a public host name.
     */
    suspend fun getReaderPage(url: String): String? {
        require(isAllowedAnimeSamaReaderUrl(url)) {
            "Anime-Sama reader requests must use an HTTPS URL on a public host."
        }
        val initialHost = URI(url).host
        val readerClient = client.withRedirectPolicy { isAllowedAnimeSamaReaderUrl(it, initialHost) }
        return limiter.serialized {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "text/html,application/xhtml+xml")
                .header("User-Agent", USER_AGENT)
                .build()
            execute(request, readerClient).use(::responseBody)
        }
    }

    /** Posts a form to the catalogue (search). Throws [IllegalArgumentException] for a non-official URL. */
    suspend fun postForm(url: String, fields: Map<String, String>): String? {
        val canonicalUrl = requireCatalogUrl(url)
        return limiter.serialized {
            val form = FormBody.Builder().apply {
                fields.forEach { (key, value) -> add(key, value) }
            }.build()
            val request = Request.Builder()
                .url(canonicalUrl)
                .post(form)
                .header("Accept", "text/html,*/*")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Origin", "https://$ACTIVE_ANIME_SAMA_HOST")
                .header("Referer", "https://$ACTIVE_ANIME_SAMA_HOST/")
                .header("User-Agent", USER_AGENT)
                .build()
            execute(request, catalogClient).use(::responseBody)
        }
    }

    private fun requireCatalogUrl(url: String): String =
        requireNotNull(normalizeAnimeSamaSiteUrl(url)) {
            "Anime-Sama catalogue requests must use an official HTTPS URL."
        }

    private fun responseBody(response: Response): String {
        if (!response.isSuccessful) {
            throw AnimeSamaHttpException(response.code)
        }
        return response.body?.string()
            ?: throw java.io.IOException("Anime-Sama returned an empty response.")
    }

    private suspend fun execute(request: Request, client: OkHttpClient): Response =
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

    private companion object {
        const val USER_AGENT = "DarkFlixTV/0.2 (prototype Android TV)"
    }
}

internal class AnimeSamaHttpException(val statusCode: Int) :
    java.io.IOException("Anime-Sama returned HTTP $statusCode.")

/** Host to which every official alias is rewritten: the one the catalogue is currently served from. */
internal const val ACTIVE_ANIME_SAMA_HOST = "anime-sama.tv"

private val OFFICIAL_ANIME_SAMA_HOSTS = setOf(
    "anime-sama.org",
    "anime-sama.si",
    "anime-sama.to",
    ACTIVE_ANIME_SAMA_HOST,
)

/** True for an official Anime-Sama host or its `www.` form. */
internal fun isAnimeSamaHost(host: String?): Boolean =
    host?.lowercase()?.removePrefix("www.") in OFFICIAL_ANIME_SAMA_HOSTS

/** True for an HTTPS URL on an official host, default port, without credentials. */
internal fun isAnimeSamaSiteUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.userInfo == null &&
        (uri.port == -1 || uri.port == 443) &&
        isAnimeSamaHost(uri.host)
}

/**
 * Rewrites an official URL (alias or `www.`) to the active host, keeping path and query exactly as sent
 * (raw, so a `%26` stays an escaped ampersand); the fragment is dropped. Null for anything else.
 */
internal fun normalizeAnimeSamaSiteUrl(url: String): String? {
    if (!isAnimeSamaSiteUrl(url)) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    return runCatching {
        URI("https://$ACTIVE_ANIME_SAMA_HOST${uri.rawPath.orEmpty()}$query").toASCIIString()
    }.getOrNull()
}

/**
 * Embed pages are fetched only over HTTPS, on a default port, without credentials and on a public host name
 * (never a local, private or numeric host). With [initialHost] set, the URL must also stay on that host, one
 * of its subdomains or an official host: this is the redirect policy.
 */
internal fun isAllowedAnimeSamaReaderUrl(url: String, initialHost: String? = null): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.userInfo == null &&
        (uri.port == -1 || uri.port == 443) &&
        isAllowedAnimeSamaReaderHost(uri.host, initialHost)
}

/** Host rule of [isAllowedAnimeSamaReaderUrl]; without [initialHost] any public host name passes. */
internal fun isAllowedAnimeSamaReaderHost(host: String?, initialHost: String? = null): Boolean {
    val name = host?.lowercase()?.removePrefix("www.")?.takeIf { it.isNotEmpty() } ?: return false
    if (isPrivateOrLocalHost(name)) return false
    val initial = initialHost?.lowercase()?.removePrefix("www.") ?: return true
    return name == initial || name.endsWith(".$initial") || isAnimeSamaHost(name)
}

/**
 * Follows redirects, but only towards URLs accepted by [isAllowed]. The check runs in a network interceptor,
 * so it sees every hop before OkHttp follows it, and a refused hop fails the call with [ProtocolException].
 */
internal fun OkHttpClient.withRedirectPolicy(isAllowed: (String) -> Boolean): OkHttpClient = newBuilder()
    .followRedirects(true)
    .followSslRedirects(true)
    .addNetworkInterceptor { chain ->
        val request = chain.request()
        val response = chain.proceed(request)
        if (response.isRedirect) {
            val target = response.header("Location")?.let(request.url::resolve)
            if (target == null || !isAllowed(target.toString())) {
                response.close()
                throw ProtocolException("Anime-Sama redirected to an untrusted URL.")
            }
        }
        response
    }
    .build()
