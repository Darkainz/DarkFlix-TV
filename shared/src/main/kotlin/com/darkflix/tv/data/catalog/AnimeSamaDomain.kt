package com.darkflix.tv.data.catalog

import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.provider.ProviderCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Host the catalogue is assumed to be served from until the domain has been resolved or restored. */
internal const val DEFAULT_ANIME_SAMA_HOST = "anime-sama.tv"

/** Page on which the site publishes its current official address. It is only ever read, never played from. */
internal const val ANIME_SAMA_DOMAIN_RELAY_URL = "https://anime-sama.pw/"

/** Official aliases that are always accepted and rewritten to the active host. */
private val ANIME_SAMA_ALIAS_HOSTS = setOf(
    "anime-sama.org",
    "anime-sama.si",
    "anime-sama.to",
    DEFAULT_ANIME_SAMA_HOST,
)

/**
 * Hosts known to impersonate the site. This is a defensive deny-list applied on top of the shape check
 * (`anime-sama.<tld>`): a destination published or named by a page is refused when it is listed here.
 */
private val knownFakeAnimeSamaHosts = setOf(
    "anime-sama.at",
    "anime-sama.com.ro",
    "anime-sama.store",
    "anime-sama.com",
    "anime-sama.vip",
    "anime-sama.net",
    "anime-sama.org.uk",
    "anime-sama1.com",
    "anime-sama-fr.xyz",
    "animesama.at",
    "animesama.li",
    "animesama.ba",
    "animesama.club",
    "animesama.beauty",
    "animes-sama.fr",
    "sama-anime.biz",
)

/**
 * The host the catalogue is currently served from, plus the hosts it used to be served from.
 *
 * The state is process-wide because the URL helpers (`isAnimeSamaHost`, `normalizeAnimeSamaSiteUrl`, the
 * parsers) are plain functions shared by the connector, the playback provider and the HTTP client, exactly
 * like the process-wide [AnimeSamaRateLimiter]. A host is accepted when it is an official alias, the active
 * host, or one of the few previous active hosts: that last rule is what lets links cached before a domain
 * change (search results, season URLs) be rewritten to the new host instead of being refused.
 *
 * Only [activate] and [restore] change the state, and both refuse anything that is not a validated
 * `anime-sama.<tld>` host (see [normalizeAnimeSamaBaseUrl]).
 */
internal object AnimeSamaHosts {
    private const val MAX_PREVIOUS_HOSTS = 4

    private data class State(val active: String, val previous: List<String>)

    @Volatile
    private var state = State(DEFAULT_ANIME_SAMA_HOST, emptyList())

    /** Bare host (no `www.`) every official URL is rewritten to. */
    val active: String get() = state.active

    /** Previously active hosts, most recent first. */
    val previous: List<String> get() = state.previous

    /** True when [host] (bare, lower case) is an official alias, the active host or a previous one. */
    fun isKnown(host: String): Boolean {
        val current = state
        return host in ANIME_SAMA_ALIAS_HOSTS || host == current.active || host in current.previous
    }

    /**
     * Makes [host] the active host and remembers the former one. Returns false, changing nothing, when [host]
     * is not a valid official host or is already active.
     */
    @Synchronized
    fun activate(host: String): Boolean {
        val bare = validatedHost(host) ?: return false
        val current = state
        if (bare == current.active) return false
        val previous = (listOf(current.active) + current.previous).filter { it != bare }.distinct()
        state = State(bare, previous.take(MAX_PREVIOUS_HOSTS))
        return true
    }

    /** Restores a persisted state; invalid entries are dropped, and an invalid [active] leaves the state untouched. */
    @Synchronized
    fun restore(active: String, previous: List<String>) {
        val bare = validatedHost(active) ?: return
        state = State(
            bare,
            previous.mapNotNull(::validatedHost).filter { it != bare }.distinct().take(MAX_PREVIOUS_HOSTS),
        )
    }

    /** Back to the default host. For tests. */
    @Synchronized
    fun reset() {
        state = State(DEFAULT_ANIME_SAMA_HOST, emptyList())
    }

    private fun validatedHost(host: String): String? {
        val bare = host.trim().lowercase(Locale.ROOT).removePrefix("www.")
        return bare.takeIf { it in ANIME_SAMA_ALIAS_HOSTS || (isAnimeSamaDomainHost(it) && it !in knownFakeAnimeSamaHosts) }
    }
}

/**
 * Persisted copy of [AnimeSamaHosts], kept in the shared provider cache under the versioned key
 * [AnimeSamaDomainManager.CACHE_KEY]. The entry expires after [AnimeSamaDomainManager.TTL_MILLIS]: the default
 * host is then used again until a failure triggers a new resolution, so a stale domain can never stick for good.
 */
@Serializable
internal data class PersistedAnimeSamaDomain(
    val active: String,
    val previous: List<String> = emptyList(),
)

/**
 * Keeps the active Anime-Sama host up to date.
 *
 * - [ensureLoaded] restores the host saved in [cache] (once per process);
 * - [recover] asks the [resolver] for the official address, but only when a request to the active host has
 *   failed, never on every request. A failed or useless resolution leaves the last known host in place, and a
 *   cool-down stops a site that is simply down from being polled over and over.
 *
 * Neither function throws (apart from cancellation): the caller keeps its own error.
 */
class AnimeSamaDomainManager(
    private val resolver: AnimeSamaDomainResolver?,
    private val cache: ProviderCache?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cooldownMillis: Long = RESOLVE_COOLDOWN_MILLIS,
) {
    private val mutex = Mutex()
    private var loaded = false
    private var lastAttemptAt: Long? = null

    /** Restores the persisted host. Idempotent; a missing, expired or unreadable entry keeps the default. */
    suspend fun ensureLoaded() {
        if (loaded) return
        mutex.withLock {
            if (loaded) return
            val raw = try {
                cache?.get(CACHE_KEY)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val saved = raw?.let { runCatching { json.decodeFromString<PersistedAnimeSamaDomain>(it) }.getOrNull() }
            if (saved != null) AnimeSamaHosts.restore(saved.active, saved.previous)
            loaded = true
        }
    }

    /**
     * Called after a request to [failedHost] failed. Returns true when the active host is now different from
     * [failedHost], so the request is worth sending again.
     */
    suspend fun recover(failedHost: String): Boolean {
        val resolver = resolver ?: return false
        return mutex.withLock {
            // Another caller already moved the host while this one was waiting.
            if (AnimeSamaHosts.active != failedHost) return@withLock true
            val now = clock()
            val last = lastAttemptAt
            if (last != null && now - last < cooldownMillis) return@withLock false
            lastAttemptAt = now

            val baseUrl = try {
                resolver.resolve()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withLock false
            }
            val host = runCatching { URI(baseUrl).host }.getOrNull() ?: return@withLock false
            if (!AnimeSamaHosts.activate(host)) return@withLock false
            persist()
            true
        }
    }

    private suspend fun persist() {
        val payload = PersistedAnimeSamaDomain(AnimeSamaHosts.active, AnimeSamaHosts.previous)
        try {
            cache?.put(CACHE_KEY, json.encodeToString(PersistedAnimeSamaDomain.serializer(), payload), TTL_MILLIS)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Best effort: the host stays active for this process even if it cannot be saved.
        }
    }

    companion object {
        /** Versioned so a change of format invalidates old entries. */
        internal const val CACHE_KEY = "anime-sama:domain:v1"
        internal const val TTL_MILLIS = 30L * 24L * 60L * 60L * 1000L
        internal const val RESOLVE_COOLDOWN_MILLIS = 5L * 60L * 1000L
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * Finds the official Anime-Sama address by reading the relay page where the site publishes it.
 *
 * 1. The relay page must publish a link labelled "Accéder à Anime-Sama" whose destination is valid
 *    (HTTPS, official `anime-sama.<tld>` shape, not a known fake host: see [normalizeAnimeSamaBaseUrl]).
 * 2. That destination is opened; when it carries the official transfer notice ("transfert vers" /
 *    "déménage sur"), the host it names wins, then the host the request finally landed on.
 *
 * Redirects stay within the relay and valid official hosts, requests go through [limiter] and [SafeDns],
 * and pages are read with a size cap. Anything else fails with [IOException].
 */
class AnimeSamaDomainResolver(
    client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .dns(SafeDns())
        .build(),
    private val limiter: AnimeSamaRateLimiter = AnimeSamaRateLimiter.Shared,
) {
    private val pageClient = client.withRedirectPolicy(::isAllowedResolverUrl)

    /** Returns the validated base URL (`https://anime-sama.xx`) the site currently publishes. */
    suspend fun resolve(): String {
        val relayHtml = fetchPage(ANIME_SAMA_DOMAIN_RELAY_URL).html
        val published = Jsoup.parse(relayHtml, ANIME_SAMA_DOMAIN_RELAY_URL).select("a[href]")
            .firstNotNullOfOrNull { link ->
                if (!link.text().trim().lowercase(Locale.ROOT).contains("accéder à anime-sama")) return@firstNotNullOfOrNull null
                normalizeAnimeSamaBaseUrl(link.absUrl("href"))
            }
            ?: throw IOException("No verified Anime-Sama destination was published.")

        val destination = try {
            fetchPage("$published/")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            // The relay is the authority: an unreachable destination is still the one it publishes.
            return published
        }
        return animeSamaTransferDestination(destination.html)
            ?: animeSamaBaseUrlFromUrl(destination.finalUrl)
            ?: published
    }

    private class Page(val html: String, val finalUrl: String)

    private suspend fun fetchPage(url: String): Page = limiter.serialized {
        val request = Request.Builder()
            .url(url)
            .header("Accept", "text/html")
            .header("User-Agent", ANIME_SAMA_USER_AGENT)
            .build()
        pageClient.await(request).use { response ->
            if (!response.isSuccessful) throw AnimeSamaHttpException(response.code)
            val body = response.peekBody(MAX_PAGE_BYTES).string()
            if (body.isBlank()) throw IOException("Anime-Sama domain page was empty.")
            Page(body, response.request.url.toString())
        }
    }

    private companion object {
        const val MAX_PAGE_BYTES = 512L * 1024L
    }
}

private val transferNotice = Regex(
    """(?i)(?:transfert vers|déménage sur)\s+(?:https?://)?(?:www\.)?(anime-sama\.[a-z]{2,})""",
)

private fun animeSamaTransferDestination(html: String): String? {
    val domain = transferNotice.find(Jsoup.parse(html).text())?.groupValues?.get(1) ?: return null
    return normalizeAnimeSamaBaseUrl("https://$domain")
}

/** A redirect of the resolver may only land on the relay or on a valid official host, over HTTPS. */
private fun isAllowedResolverUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase(Locale.ROOT)?.removePrefix("www.") ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.userInfo == null &&
        (uri.port == -1 || uri.port == 443) &&
        (host == RELAY_HOST || normalizeAnimeSamaBaseUrl("https://$host") != null)
}

private val RELAY_HOST = URI(ANIME_SAMA_DOMAIN_RELAY_URL).host

/**
 * Validates an official base URL and returns it as `https://<bare host>`, or null. Requires HTTPS, the default
 * port, no credentials, no path, query or fragment, the official `anime-sama.<tld>` shape and a host that is
 * not on the deny-list of known fake domains.
 */
internal fun normalizeAnimeSamaBaseUrl(value: String): String? {
    val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
    val host = uri.host?.lowercase(Locale.ROOT) ?: return null
    val bare = host.removePrefix("www.")
    if (!uri.scheme.equals("https", ignoreCase = true) ||
        uri.userInfo != null ||
        uri.port !in setOf(-1, 443) ||
        uri.path.orEmpty() !in setOf("", "/") ||
        uri.query != null ||
        uri.fragment != null ||
        !isAnimeSamaDomainHost(bare) ||
        bare in knownFakeAnimeSamaHosts
    ) {
        return null
    }
    return "https://$bare"
}

/** True for the official `anime-sama.<tld>` shape. The relay page itself is not a catalogue host. */
internal fun isAnimeSamaDomainHost(host: String): Boolean {
    val bare = host.lowercase(Locale.ROOT).removePrefix("www.")
    return Regex("""^anime-sama\.[a-z]{2,}$""").matches(bare) && bare != RELAY_HOST
}

/** `https://<host>` of [url] when it is a valid official base, else null. */
internal fun animeSamaBaseUrlFromUrl(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host ?: return null
    val scheme = uri.scheme ?: return null
    val port = if (uri.port == -1) "" else ":${uri.port}"
    return normalizeAnimeSamaBaseUrl("$scheme://$host$port")
}
