package com.darkflix.tv.data.catalog

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.core.isPrivateOrLocalHost
import com.darkflix.tv.domain.model.PlayerAvailability
import com.darkflix.tv.domain.model.PlayerMode
import com.darkflix.tv.domain.model.PlayerOption
import org.jsoup.Jsoup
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
    return path.endsWith(".mp4") || path.endsWith(".m3u8")
}

/** Reader listing and URL resolution for an Anime-Sama season page. */
interface AnimeSamaPlayback {
    suspend fun listReaders(seasonUrl: String, episodeNumber: Int): List<PlayerOption>
    suspend fun resolvePlaybackDetailed(seasonUrl: String, episodeNumber: Int, referenceId: String): ResolvedPlayback?
}

class AnimeSamaPlaybackProvider(
    private val httpClient: AnimeSamaHttpClient = AnimeSamaHttpClient(),
) : AnimeSamaPlayback {
    override suspend fun listReaders(seasonUrl: String, episodeNumber: Int): List<PlayerOption> {
        // Not the page whose token is used to play: that one is fetched again in resolvePlaybackDetailed.
        val html = httpClient.getCatalogCached(seasonUrl) ?: return emptyList()
        val document = runCatching { Jsoup.parse(html, seasonUrl) }.getOrNull() ?: return emptyList()

        val epsMeta = Regex("""var\s+epsMeta\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()

        val hostNames = parseReaderNames(html)

        val episodeIndex = (episodeNumber - 1).coerceAtLeast(0)
        val readers = mutableListOf<PlayerOption>()

        for (readerIndex in 1..8) {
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
        val html = httpClient.getCatalog(seasonUrl) ?: return null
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
            Regex("""file\s*:\s*['"]([^'"]+\.(?:m3u8|mp4)[^'"]*)['"]""", RegexOption.IGNORE_CASE),
            Regex("""(?:src|file)\s*[:=]\s*['"]([^'"]+\.(?:m3u8|mp4)[^'"]*)['"]""", RegexOption.IGNORE_CASE),
        )
        val source = sourcePatterns
            .asSequence()
            .mapNotNull { pattern -> pattern.find(embedHtml)?.groupValues?.getOrNull(1) }
            .firstOrNull()
            ?.replace("&amp;", "&")
            ?.replace("\\/", "/")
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
            ?: "VOSTFR"
}
