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
import java.io.IOException
import java.net.ProtocolException
import java.net.URI
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** How long a season or language page is kept by [AnimeSamaHttpClient.getCatalogCached]. */
private const val PAGE_CACHE_TTL_MS = 5 * 60_000L
private const val MAX_CACHED_PAGES = 24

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
 *   official alias such as `anime-sama.org`, or a link cached on a former host, is rewritten to the active
 *   host before the request is sent.
 * - [getReaderPage]: an embed page named by the site. HTTPS only, never a local or private host.
 *
 * Redirects are never followed blindly: every hop is checked by a network interceptor (see
 * [withRedirectPolicy]) and a hop outside the policy fails the request. [client] is only a template whose
 * redirect settings are overridden, so the setting it carries is irrelevant.
 *
 * Reliability, in this order:
 * 1. every attempt goes through [limiter], so the 3 s spacing also applies to retries;
 * 2. a transient failure (HTTP 408/429/5xx, an empty body, an I/O error) is retried once, honouring a
 *    `Retry-After` of at most [MAX_RETRY_AFTER_MS]; a permanent HTTP error (404...) is never retried;
 * 3. when the catalogue request still fails in a way that suggests the site moved (no HTTP answer, 403, 410,
 *    5xx), [domain] may resolve the official address and the request is sent one last time on the new host
 *    (a single attempt, still through [limiter]).
 *    Resolution happens only after such a failure, never on every request, and a failed resolution leaves the
 *    last known host in place and the original error is thrown.
 */
class AnimeSamaHttpClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .callTimeout(15, TimeUnit.SECONDS)
        .dns(SafeDns())
        .build(),
    private val limiter: AnimeSamaRateLimiter = AnimeSamaRateLimiter.Shared,
    private val domain: AnimeSamaDomainManager? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val catalogClient = client.withRedirectPolicy(::isAnimeSamaSiteUrl)

    /** Fetches a catalogue page (or `lien.php`). Throws [IllegalArgumentException] for a non-official URL. */
    suspend fun getCatalog(url: String): String? = catalogRequest(url) { canonicalUrl ->
        Request.Builder()
            .url(canonicalUrl)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", ANIME_SAMA_USER_AGENT)
            .build()
    }

    private class CachedPage(val html: String, val fetchedAt: Long)

    private val pageCache = ConcurrentHashMap<String, CachedPage>()

    /**
     * [getCatalog] for a season or language page, kept in memory for [PAGE_CACHE_TTL_MS]. These pages are read
     * several times for one title (the details, each language, each episode) and each read costs a request
     * spaced by [limiter]. Never use it for `lien.php`. For the page whose `epsJeton` is about to be used,
     * pass a short [maxAgeMillis]: the age is counted from the fetch, so reading the page again never renews it.
     */
    suspend fun getCatalogCached(url: String, maxAgeMillis: Long = PAGE_CACHE_TTL_MS): String? {
        cachedCatalog(url, maxAgeMillis)?.let { return it }
        val html = getCatalog(url) ?: return null
        if (pageCache.size >= MAX_CACHED_PAGES) pageCache.clear()
        pageCache[url] = CachedPage(html, clock())
        return html
    }

    /** The page kept by [getCatalogCached] if it was fetched less than [maxAgeMillis] ago; no request. */
    fun cachedCatalog(url: String, maxAgeMillis: Long = PAGE_CACHE_TTL_MS): String? =
        pageCache[url]?.takeIf { clock() - it.fetchedAt < minOf(maxAgeMillis, PAGE_CACHE_TTL_MS) }?.html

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
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("User-Agent", ANIME_SAMA_USER_AGENT)
            .build()
        // Most reader pages live on third-party hosts (Vidmoly, etc.): putting them through the site's
        // 3-second spacing limiter serializes every reader behind each other and multiplied download-probe
        // times by 10 s per reader. One named on the site's own host keeps that spacing.
        val onSite = isAnimeSamaHost(initialHost)
        return fetchWithRetry {
            if (onSite) fetchOnce(request, readerClient) else read(request, readerClient)
        }
    }

    /** Posts a form to the catalogue (search). Throws [IllegalArgumentException] for a non-official URL. */
    suspend fun postForm(url: String, fields: Map<String, String>): String? =
        catalogRequest(url) { canonicalUrl ->
            val origin = "https://${requireNotNull(URI(canonicalUrl).host)}"
            val form = FormBody.Builder().apply {
                fields.forEach { (key, value) -> add(key, value) }
            }.build()
            Request.Builder()
                .url(canonicalUrl)
                .post(form)
                .header("Accept", "text/html,*/*")
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .header("User-Agent", ANIME_SAMA_USER_AGENT)
                .build()
        }

    /**
     * Sends a catalogue request built by [build] from the canonical (active host) form of [url].
     * [build] runs again for every attempt, so a request retried after a domain change targets the new host.
     */
    private suspend fun catalogRequest(url: String, build: (canonicalUrl: String) -> Request): String {
        domain?.ensureLoaded()
        requireCatalogUrl(url)
        val attemptedHost = AnimeSamaHosts.active
        return try {
            fetchWithRetry { fetchOnce(build(requireCatalogUrl(url)), catalogClient) }
        } catch (failure: IOException) {
            if (!failure.suggestsDomainChange() || domain?.recover(attemptedHost) != true) throw failure
            // The host has changed: one last attempt on the new one, rewritten from the original URL.
            fetchOnce(build(requireCatalogUrl(url)), catalogClient)
        }
    }

    private fun requireCatalogUrl(url: String): String =
        requireNotNull(normalizeAnimeSamaSiteUrl(url)) {
            "Anime-Sama catalogue requests must use an official HTTPS URL."
        }

    private suspend fun read(request: Request, client: OkHttpClient): String =
        client.await(request).use { response ->
            if (!response.isSuccessful) {
                throw AnimeSamaHttpException(response.code, response.header("Retry-After")?.let(::parseRetryAfterMillis))
            }
            response.body?.string()?.takeIf { it.isNotBlank() } ?: throw EmptyResponseException()
        }

    /** One request to the site through the limiter, body read inside the lock so the next request waits for it. */
    private suspend fun fetchOnce(request: Request, client: OkHttpClient): String =
        limiter.serialized { read(request, client) }

    /** Runs [attempt] and, if it fails transiently, once more (after any `Retry-After`). */
    private suspend fun fetchWithRetry(attempt: suspend () -> String): String =
        try {
            attempt()
        } catch (failure: IOException) {
            val pause = failure.retryPauseMillis() ?: throw failure
            if (pause > 0L) delay(pause)
            attempt()
        }
}

/** Longest `Retry-After` the client agrees to wait for; a longer one is reported as the failure it is. */
internal const val MAX_RETRY_AFTER_MS = 30_000L

internal const val ANIME_SAMA_USER_AGENT = "DarkFlixTV/0.2 (prototype Android TV)"

/** The site answered 2xx with an empty body. Transient, hence retried once. */
internal class EmptyResponseException : java.io.IOException("Anime-Sama returned an empty response.")

internal class AnimeSamaHttpException(val statusCode: Int, val retryAfterMillis: Long? = null) :
    java.io.IOException("Anime-Sama returned HTTP $statusCode.")

/** True for the HTTP statuses worth one more try: timeout, rate limit and server errors. */
internal fun Int.isRetryableAnimeSamaStatus(): Boolean =
    this == 408 || this == 429 || this in 500..599

/**
 * Pause before the single retry of a failed request, or null when the failure must not be retried: a permanent
 * HTTP error, a `Retry-After` longer than [MAX_RETRY_AFTER_MS], or a refused redirect ([ProtocolException]).
 */
internal fun java.io.IOException.retryPauseMillis(): Long? = when (this) {
    is AnimeSamaHttpException -> {
        val wait = retryAfterMillis
        if (!statusCode.isRetryableAnimeSamaStatus() || (wait != null && wait > MAX_RETRY_AFTER_MS)) null else wait ?: 0L
    }
    is ProtocolException -> null
    else -> 0L
}

/**
 * True when the failure may mean the site moved to another domain: no HTTP answer at all (DNS, connection,
 * TLS, timeout, redirect to an unknown host), or an answer typical of a dead or parked domain. A 404 or a 429
 * says nothing about the domain, nor does an empty body.
 */
internal fun java.io.IOException.suggestsDomainChange(): Boolean = when (this) {
    is AnimeSamaHttpException -> statusCode == 403 || statusCode == 410 || statusCode in 500..599
    is EmptyResponseException -> false
    else -> true
}

/**
 * Parses a `Retry-After` header: a number of seconds or an HTTP date. Null when it is neither; a date in the
 * past gives 0.
 */
internal fun parseRetryAfterMillis(
    value: String,
    nowMillis: Long = System.currentTimeMillis(),
): Long? {
    val normalized = value.trim()
    normalized.toLongOrNull()?.let { seconds ->
        return if (seconds >= 0L) seconds.coerceAtMost(Long.MAX_VALUE / 1_000L) * 1_000L else null
    }
    val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("GMT")
    }
    val position = ParsePosition(0)
    val retryAt = parser.parse(normalized, position) ?: return null
    if (position.index != normalized.length) return null
    return (retryAt.time - nowMillis).coerceAtLeast(0L)
}

/** Sends [request] and suspends until the response headers arrive; cancelling the coroutine cancels the call. */
internal suspend fun OkHttpClient.await(request: Request): Response =
    suspendCancellableCoroutine { continuation ->
        val call = newCall(request)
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

/** Host to which every official alias is rewritten: the one the catalogue is currently served from. */
internal val activeAnimeSamaHost: String get() = AnimeSamaHosts.active

/** True for an official Anime-Sama host (alias, active or former host) or its `www.` form. */
internal fun isAnimeSamaHost(host: String?): Boolean {
    val bare = host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return false
    return AnimeSamaHosts.isKnown(bare)
}

/** True for an HTTPS URL on an official host, default port, without credentials. */
internal fun isAnimeSamaSiteUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.userInfo == null &&
        (uri.port == -1 || uri.port == 443) &&
        isAnimeSamaHost(uri.host)
}

/**
 * Rewrites an official URL (alias, `www.` or former host) to the active host, keeping path and query exactly
 * as sent (raw, so a `%26` stays an escaped ampersand); the fragment is dropped. Null for anything else.
 */
internal fun normalizeAnimeSamaSiteUrl(url: String): String? {
    if (!isAnimeSamaSiteUrl(url)) return null
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    return runCatching {
        URI("https://${AnimeSamaHosts.active}${uri.rawPath.orEmpty()}$query").toASCIIString()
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
