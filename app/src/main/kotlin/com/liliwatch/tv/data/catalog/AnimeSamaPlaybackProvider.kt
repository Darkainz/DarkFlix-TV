package com.liliwatch.tv.data.catalog

import com.liliwatch.tv.domain.model.PlayerAvailability
import com.liliwatch.tv.domain.model.PlayerMode
import com.liliwatch.tv.domain.model.PlayerOption
import org.jsoup.Jsoup
import java.net.URI

class AnimeSamaPlaybackProvider(
    private val httpClient: AnimeSamaHttpClient = AnimeSamaHttpClient(),
) {
    suspend fun listReaders(seasonUrl: String, episodeNumber: Int): List<PlayerOption> {
        val html = httpClient.get(seasonUrl) ?: return emptyList()
        val document = runCatching { Jsoup.parse(html, seasonUrl) }.getOrNull() ?: return emptyList()

        val epsMeta = Regex("""var\s+epsMeta\s*=\s*(\{.*?\});""", RegexOption.DOT_MATCHES_ALL)
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            .orEmpty()

        val hostNames = mutableMapOf<String, String>()
        Regex(""""([^"]+)"\s*:\s*\["([^"]+)"""")
            .findAll(epsMeta)
            .forEach { match ->
                hostNames[match.groupValues[1]] = match.groupValues[2]
            }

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
            val sourceName = hostNames[sourceHost] ?: sourceHost

            readers += PlayerOption(
                id = "reader-$readerIndex-$referenceId",
                label = "Lecteur $readerIndex — ${sourceName}",
                availability = PlayerAvailability.AVAILABLE,
                mode = PlayerMode.EMBEDDED_WEB,
                statusNote = "Source disponible dans la page Anime-Sama",
                sourceName = sourceName,
                referenceId = referenceId,
                language = seasonLanguage(seasonUrl),
            )
        }
        return readers.distinctBy { it.referenceId }
    }

    suspend fun resolvePlayback(seasonUrl: String, episodeNumber: Int, referenceId: String): String? {
        val html = httpClient.get(seasonUrl) ?: return null
        val token = Regex("""var\s+epsJeton\s*=\s*"([^"]+)"""")
            .find(html)
            ?.groupValues
            ?.getOrNull(1)
            ?: return null

        val resolvedUrl = "https://anime-sama.tv/api/lien.php" +
            "?j=${java.net.URLEncoder.encode(token, "UTF-8")}" +
            "&l=$referenceId"
        val json = httpClient.get(resolvedUrl) ?: return null
        val url = Regex(""""u"\s*:\s*"([^"]+)"""")
            .find(json)
            ?.groupValues
            ?.getOrNull(1)
            ?: return null
        val directUrl = runCatching { URI(url).toString() }.getOrNull()
            ?: return null

        if (directUrl.lowercase().contains(".mp4") ||
            directUrl.lowercase().contains(".m3u8")
        ) {
            return directUrl
        }

        val embedHtml = httpClient.get(directUrl) ?: return directUrl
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
            ?: return directUrl

        return if (source.startsWith("http")) {
            source
        } else {
            runCatching {
                URI(directUrl).resolve(source).toString()
            }.getOrNull() ?: directUrl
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
