package com.darkflix.tv.data.catalog

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.core.isPrivateOrLocalHost
import com.darkflix.tv.domain.model.PlayerAvailability
import com.darkflix.tv.domain.model.PlayerMode
import com.darkflix.tv.domain.model.PlayerOption
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.URI

/** Result of [AnimeSamaPlaybackProvider.resolvePlaybackDetailed]; [embedUrl] is set when [url] was read from an embed page. */
data class ResolvedPlayback(val url: String, val embedUrl: String?)

/**
 * Reads the `u` field of an Anime-Sama `lien.php` response. The field is real JSON (slashes are usually
 * escaped as `\/`), so it is parsed, not matched with a regex. Only http(s) URLs are accepted.
 */
internal fun parseLienUrl(json: String): String? {
    val element = runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return null
    val value = (element["u"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim() ?: return null
    return value.takeIf(::isHttpUrl)
}

private val READER_NAME = Regex(""""([^"\s]+\.[^"\s]+)"\s*:\s*\{\s*"nom"\s*:\s*"([^"\\]+)"""")

/**
 * Names the season page gives its readers, by host (`"ansembed.net":{"nom":"Vidmoly",...}`). Hosts change
 * often and mean nothing to the viewer; a host the page does not name keeps its address.
 */
internal fun parseReaderNames(html: String): Map<String, String> =
    READER_NAME.findAll(html).associate { it.groupValues[1].lowercase() to it.groupValues[2].trim() }
        .filterValues { it.isNotEmpty() }

/** True for an absolute http(s) URL with a host. */
internal fun isHttpUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return (uri.scheme.equals("https", ignoreCase = true) || uri.scheme.equals("http", ignoreCase = true)) &&
        !uri.host.isNullOrBlank() && !isPrivateOrLocalHost(uri.host)
}

private fun hasMediaExtension(url: String): Boolean {
    val path = runCatching { URI(url).path }.getOrNull().orEmpty().lowercase()
    return path.endsWith(".mp4") || path.endsWith(".m3u8") || path.endsWith(".mpd")
}

/** Reader listing and URL resolution for an Anime-Sama season page. */
interface AnimeSamaPlayback {
    suspend fun listReaders(seasonUrl: String, episodeNumber: Int): List<PlayerOption>
    suspend fun resolvePlaybackDetailed(seasonUrl: String, episodeNumber: Int, referenceId: String): ResolvedPlayback?
}

class AnimeSamaPlaybackProvider(
    private val httpClient: AnimeSamaHttpClient = AnimeSamaHttpClient(),
) : AnimeSamaPlayback {
    private val sessionPageMutex = Mutex()
    private val sessionPages = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    /**
     * Returns the season page HTML carrying `epsJeton`. [listReaders] has usually just fetched it seconds
     * ago: reusing that in-memory page (up to [SESSION_PAGE_TTL_MS]) avoids re-queueing every reader behind
     * the site's 3-second rate limiter just to re-download the same token. Concurrent misses for one season
     * still share a single fresh fetch.
     */
    private suspend fun sessionCatalogHtml(seasonUrl: String): String? {
        sessionPages[seasonUrl]?.let { (html, at) ->
            if (System.currentTimeMillis() - at < SESSION_PAGE_TTL_MS) return html
        }
        return sessionPageMutex.withLock {
            val now = System.currentTimeMillis()
            val cached = sessionPages[seasonUrl]
            if (cached != null && now - cached.second < SESSION_PAGE_TTL_MS) {
                cached.first
            } else {
                val fresh = httpClient.getCatalog(seasonUrl)
                if (fresh != null) sessionPages[seasonUrl] = fresh to System.currentTimeMillis()
                fresh
            }
        }
    }

    override suspend fun listReaders(seasonUrl: String, episodeNumber: Int): List<PlayerOption> {
        val html = httpClient.getCatalogCached(seasonUrl) ?: return emptyList()
        sessionPages[seasonUrl] = html to System.currentTimeMillis()
        return parseReaders(html, seasonUrl, episodeNumber)
    }

    /** Pure reader-table parser: discovers every declared epsN block (including eps9+), no E1 fallback. */
    internal fun parseReaders(html: String, seasonUrl: String, episodeNumber: Int): List<PlayerOption> {
        if (episodeNumber < 1) return emptyList()
        val epsMeta = Regex("""var\s+epsMeta\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()

        val hostNames = parseReaderNames(html)
        val episodeIndex = episodeNumber - 1
        val readers = mutableListOf<PlayerOption>()
        val readerIndices = Regex("""var\s+eps([0-9]{1,3})\s*=\s*\[""")
            .findAll(html)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .distinct()
            .sorted()
            .take(MAX_READERS)
            .toList()

        for (readerIndex in readerIndices) {
            val epsContent = Regex(
                """var\s+eps$readerIndex\s*=\s*\[(.*?)\];""",
                RegexOption.DOT_MATCHES_ALL,
            ).find(html)?.groupValues?.getOrNull(1).orEmpty()
            if (epsContent.isBlank()) continue

            val references = Regex(""""lien:([0-9]+)"|'lien:([0-9]+)'""")
                .findAll(epsContent)
                .mapNotNull {
                    it.groupValues[1].ifBlank { it.groupValues[2] }
                }
                .toList()
            val referenceId = references.getOrNull(episodeIndex) ?: continue
            val hosts = epsMetaHostList(epsMeta, referenceId)
            val sourceHost = hosts.firstOrNull() ?: continue
            val sourceName = hostNames[sourceHost.lowercase()] ?: sourceHost

            readers += PlayerOption(
                id = "reader-$readerIndex-$referenceId",
                label = AppStrings.get(Texts.animesama_reader_label, readerIndex, sourceName),
                availability = PlayerAvailability.AVAILABLE,
                mode = PlayerMode.EMBEDDED_WEB,
                statusNote = AppStrings.get(Texts.animesama_reader_note),
                sourceName = sourceName,
                referenceId = referenceId,
                // Empty when the season URL does not declare a version: the caller must not guess VOSTFR.
                language = seasonLanguage(seasonUrl),
            )
        }
        return readers.distinctBy { it.referenceId }
    }

    suspend fun resolvePlayback(seasonUrl: String, episodeNumber: Int, referenceId: String): String? =
        resolvePlaybackDetailed(seasonUrl, episodeNumber, referenceId)?.url

    /**
     * Like [resolvePlayback], but also reports the embed page the URL was extracted from, so the player
     * can send the Referer/Origin that host expects.
     */
    override suspend fun resolvePlaybackDetailed(
        seasonUrl: String,
        episodeNumber: Int,
        referenceId: String,
    ): ResolvedPlayback? {
        if (episodeNumber < 1) return null
        val html = sessionCatalogHtml(seasonUrl) ?: return null
        val token = Regex("""var\s+epsJeton\s*=\s*"([^"]+)"""")
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?: return null

        val resolvedUrl = "https://$activeAnimeSamaHost/api/lien.php" +
            "?j=${java.net.URLEncoder.encode(token, "UTF-8")}" +
            "&l=${java.net.URLEncoder.encode(referenceId, "UTF-8")}"
        val json = httpClient.getCatalog(resolvedUrl) ?: return null
        val directUrl = parseLienUrl(json) ?: return null

        if (hasMediaExtension(directUrl)) return ResolvedPlayback(directUrl, embedUrl = null)

        val embedHtml = fetchEmbedPage(directUrl) ?: return ResolvedPlayback(directUrl, embedUrl = null)
        val sourcePatterns = listOf(
            Regex("""sources\s*:\s*\[\s*\{\s*file\s*:\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE),
            Regex("""file\s*:\s*['"]([^'"]+\.(?:m3u8|mp4|mpd|m4v)[^'"]*)['"]""", RegexOption.IGNORE_CASE),
            Regex("""(?:src|file)\s*[:=]\s*['"]([^'"]+\.(?:m3u8|mp4|mpd|m4v)[^'"]*)['"]""", RegexOption.IGNORE_CASE),
        )
        val source = sourcePatterns
            .asSequence()
            .mapNotNull { pattern -> pattern.find(embedHtml)?.groupValues?.getOrNull(1) }
            .firstOrNull()
            ?.replace("&amp;", "&")
            ?.replace("\\/", "/")
            ?.replace("\\u002F", "/")
            ?.trim()
            ?: return ResolvedPlayback(directUrl, embedUrl = null)

        val absolute = if (source.startsWith("http")) {
            source
        } else {
            runCatching { URI(directUrl).resolve(source).toString() }.getOrNull()
        }
        return if (absolute != null && isHttpUrl(absolute)) {
            ResolvedPlayback(absolute, embedUrl = directUrl)
        } else {
            ResolvedPlayback(directUrl, embedUrl = null)
        }
    }

    /**
     * Reads the embed page to look for a direct media file. Best effort: a refused host, a refused redirect
     * or a failed request leaves the embed page itself to be played, so none of them aborts the resolution.
     */
    private suspend fun fetchEmbedPage(embedUrl: String): String? {
        if (!isAllowedAnimeSamaReaderUrl(embedUrl)) return null
        return try {
            httpClient.getReaderPage(embedUrl)
        } catch (_: java.io.IOException) {
            null
        }
    }

    private fun epsMetaHostList(epsMeta: String, referenceId: String): List<String> {
        val escaped = Regex.escape(referenceId)
        val entry = Regex(""""$escaped"\s*:\s*\[(.*?)\]""")
            .find(epsMeta)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()
        return Regex(""""([^"]+)"""")
            .findAll(entry)
            .map { it.groupValues[1] }
            .toList()
    }

    private fun seasonLanguage(seasonUrl: String): String =
        Regex("""/(vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)(?:/|$)""")
            .find(seasonUrl.lowercase())
            ?.groupValues
            ?.getOrNull(1)
            ?.uppercase()
            .orEmpty()
}

private const val MAX_READERS = 32
private const val SESSION_PAGE_TTL_MS = 60_000L
