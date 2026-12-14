package com.darkflix.tv.data.catalog

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.catalogVersionOption
import com.darkflix.tv.data.metadata.normalizeAnimeTitle
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.net.URI
import android.util.Log
import java.io.IOException

/**
 * Catalog connector contract reserved for V1 after written authorization.
 */
interface AuthorizedCatalogProvider {
    val providerName: String
    fun listEntries(): List<Media>
}

@Serializable
data class AnimeSamaSearchEntry(
    val slug: String,
    val title: String,
    val detailUrl: String,
    val posterUrl: String?,
)

@Serializable
data class AnimeSamaSeason(
    val name: String,
    val url: String,
    val language: String = "Inconnue",
    val contentType: String = "Série",
    val seasonNumber: Int? = null,
)

@Serializable
data class AnimeSamaDetails(
    val slug: String,
    val title: String,
    val synopsis: String?,
    val posterUrl: String?,
    val seasons: List<AnimeSamaSeason>,
    val availableLanguages: List<String> = emptyList(),
    val languageSeasonUrls: Map<String, String> = emptyMap(),
    val isFilm: Boolean = false,
    val hasCatalogEpisodes: Boolean = false,
)

@Serializable
data class AnimeSamaEpisode(
    val number: Int,
    val reference: String?,
)

interface AnimeSamaCatalogSearchSource {
    suspend fun search(query: String): List<AnimeSamaSearchEntry>
    suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails?
}

/** What the DarkFlix provider needs from the site: search/details plus episode and language pages. */
interface AnimeSamaCatalogSource : AnimeSamaCatalogSearchSource {
    suspend fun getEpisodes(seasonUrl: String): List<AnimeSamaEpisode>
    suspend fun getSeasonsForLanguage(languageUrl: String): List<AnimeSamaSeason>
}

class AnimeSamaHtmlConnector(
    private val httpClient: AnimeSamaHttpClient = AnimeSamaHttpClient(),
) : AnimeSamaCatalogSource {
    companion object {
        private const val BASE_URL = "https://anime-sama.tv"
    }

    override suspend fun search(query: String): List<AnimeSamaSearchEntry> {
        if (query.trim().length < 2) return emptyList()
        val html = httpClient.postForm(
            "$BASE_URL/template-php/defaut/fetch.php",
            mapOf("query" to query.trim()),
        ) ?: throw IOException("Anime-Sama returned no search response.")
        if (html.isNullOrBlank()) {
            Log.w("AnimeSama", "Empty search response")
            throw IOException("Anime-Sama returned an empty search response.")
        }
        val entries = parseAnimeSamaSearchResults(html, query, BASE_URL)
        return entries
    }

    suspend fun getHomepageEntries(): List<AnimeSamaSearchEntry> =
        search("")

    override suspend fun getEpisodes(seasonUrl: String): List<AnimeSamaEpisode> {
        val html = httpClient.get(seasonUrl)
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Anime-Sama returned an empty season page.")
        return parseAnimeSamaEpisodeReferencesFromHtml(html)
    }

    override suspend fun getSeasonsForLanguage(languageUrl: String): List<AnimeSamaSeason> {
        require(isAnimeSamaCatalogUrl(languageUrl)) {
            "Language page must be an Anime-Sama catalogue URL."
        }
        val html = httpClient.get(languageUrl) ?: return emptyList()
        if (html.isBlank()) throw IOException("Anime-Sama returned an empty language page.")
        val document = Jsoup.parse(html, languageUrl)
        return parseAnimeSamaSeasonOptions(document)
    }

    override suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails? {
        val detailUrl = normalizeAnimeSamaDetailUrl(entry.detailUrl, entry.slug) ?: return null
        val detailHtml = httpClient.get(detailUrl)
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Anime-Sama returned an empty anime page.")
        val document = runCatching {
            Jsoup.parse(detailHtml, detailUrl)
        }.getOrNull() ?: return null

        val title = document.selectFirst("meta[property=og:title]")
            ?.attr("content")
            ?.substringBefore(" - ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: entry.title
        val synopsis = document.selectFirst("meta[name=description]")
            ?.attr("content")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val posterUrl = document.selectFirst("meta[property=og:image]")
            ?.attr("content")
            ?.takeIf { it.startsWith("https://") }


        val declaredSeasons = orderAnimeSamaSeasons(
            parseAnimeSamaCatalogSeasons(document, entry.slug, detailUrl),
        )
        val firstSeason = declaredSeasons.firstOrNull()
        val seasonHtml = firstSeason?.let { loadSeasonHtml(it.url) }
        val seasonDocument = seasonHtml?.let { Jsoup.parse(it, firstSeason.url) }
        val declaredLanguageUrls = LinkedHashMap<String, String>()
        declaredSeasons.forEach { season ->
            catalogVersionOption(season.language)?.let { language ->
                if (language !in declaredLanguageUrls) {
                    declaredLanguageUrls[language] = season.url
                }
            }
        }
        val languageSeasonUrls = declaredLanguageUrls.apply {
            putAll(seasonDocument?.let(::parseAnimeSamaLanguageUrls).orEmpty())
        }
        val selectedLanguage = firstSeason?.url?.let { url ->
            Regex("/(vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)(?:/|$)")
                .find(url)
                ?.groupValues
                ?.getOrNull(1)
                ?.uppercase()
        }
        val availableLanguages = languageSeasonUrls.keys.toList()
        val pageSeasons = seasonDocument?.let(::parseAnimeSamaSeasonOptions).orEmpty()
        val seasons = orderAnimeSamaSeasons(
            (declaredSeasons + pageSeasons).filter { season ->
                selectedLanguage == null ||
                    catalogVersionOption(season.language) == catalogVersionOption(selectedLanguage)
            },
        )
        val hasCatalogEpisodes = hasEpisodeReferencesInAnySeason(declaredSeasons, seasonHtml) {
            url -> loadSeasonHtml(url)
        }

        val isFilm = seasons.any { it.contentType == "Film" } &&
            seasons.none { it.contentType == "Série" }

        return AnimeSamaDetails(
            slug = entry.slug,
            title = title,
            synopsis = synopsis,
            posterUrl = posterUrl,
            seasons = seasons,
            availableLanguages = availableLanguages,
            languageSeasonUrls = languageSeasonUrls,
            isFilm = isFilm,
            hasCatalogEpisodes = hasCatalogEpisodes,
        )
    }

    private suspend fun loadSeasonHtml(url: String): String? {
        return try {
            httpClient.get(url)
                ?.takeIf { it.isNotBlank() }
                ?: throw IOException("Anime-Sama returned an empty season page.")
        } catch (notFound: AnimeSamaHttpException) {
            if (notFound.statusCode == 404) null else throw notFound
        }
    }
}

internal fun normalizeAnimeSamaDetailUrl(url: String, slug: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val host = uri.host?.lowercase()
    val expectedPath = "/catalogue/${slug.trim('/')}"
    if (uri.scheme != "https" ||
        host !in setOf("anime-sama.tv", "www.anime-sama.tv") ||
        !uri.path.trimEnd('/').equals(expectedPath, ignoreCase = true)
    ) {
        return null
    }
    return runCatching {
        URI(uri.scheme, null, uri.host, uri.port, "$expectedPath/", null, null).toASCIIString()
    }.getOrNull()
}

internal suspend fun hasEpisodeReferencesInAnySeason(
    seasons: List<AnimeSamaSeason>,
    firstSeasonHtml: String?,
    loadSeasonHtml: suspend (String) -> String?,
): Boolean {
    for ((index, season) in seasons.withIndex()) {
        val html = if (index == 0) firstSeasonHtml else loadSeasonHtml(season.url)
        if (html != null && parseAnimeSamaEpisodeReferencesFromHtml(html).isNotEmpty()) {
            return true
        }
    }
    return false
}

internal fun parseAnimeSamaSearchResults(
    html: String,
    query: String,
    baseUrl: String,
): List<AnimeSamaSearchEntry> {
    val document = Jsoup.parse(html, baseUrl)
    val normalizedQuery = normalizeAnimeTitle(query).replace(" ", "")

    return document.select("a[href*=/catalogue/]")
        .mapNotNull { link ->
            val href = link.attr("href").trim()
            val title = link.selectFirst("h2, h3, strong")
                ?.text()
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: link.text().trim().takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null

            val absoluteUrl = link.absUrl("href").ifBlank { "$baseUrl$href" }
            val uri = runCatching { URI(absoluteUrl) }.getOrNull() ?: return@mapNotNull null
            val hostAllowed = uri.host?.lowercase() in setOf("anime-sama.tv", "www.anime-sama.tv")
            if (!hostAllowed) return@mapNotNull null

            val pathParts = uri.path.split("/").filter { it.isNotEmpty() }
            val catalogueIndex = pathParts.indexOf("catalogue")
            val slug = pathParts.getOrNull(catalogueIndex + 1)?.trim().orEmpty()
            if (slug.isEmpty()) return@mapNotNull null

            val searchableTitle = normalizeAnimeTitle(title).replace(" ", "")
            if (normalizedQuery.isNotEmpty() &&
                normalizedQuery !in searchableTitle &&
                searchableTitle !in normalizedQuery
            ) return@mapNotNull null

            val detailUrl = normalizeAnimeSamaDetailUrl(absoluteUrl, slug)
                ?: return@mapNotNull null
            val posterUrl = link.selectFirst("img[src]")
                ?.absUrl("src")
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }

            AnimeSamaSearchEntry(
                slug = slug,
                title = title,
                detailUrl = detailUrl,
                posterUrl = posterUrl,
            )
        }
        .distinctBy { it.slug }
        .take(30)
}

internal fun findFirstCatalogSeason(
    document: Document,
    slug: String,
    detailUrl: String,
): AnimeSamaSeason? = parseAnimeSamaCatalogSeasons(document, slug, detailUrl).firstOrNull()

internal fun orderAnimeSamaSeasons(seasons: List<AnimeSamaSeason>): List<AnimeSamaSeason> =
    seasons.distinctBy { it.url }
        .sortedWith(
            compareBy<AnimeSamaSeason> { it.contentType != "Série" }
                .thenBy { it.seasonNumber ?: Int.MAX_VALUE },
        )

internal fun parseAnimeSamaEpisodeReferences(raw: String): List<AnimeSamaEpisode> =
    Regex(""""([^"]*)"|'([^']*)'""")
        .findAll(raw)
        .mapIndexedNotNull { index, match ->
            val reference = match.groupValues.getOrNull(1)
                ?.takeIf { it.isNotEmpty() }
                ?: match.groupValues.getOrNull(2)
                    ?.takeIf { it.isNotEmpty() }
                ?: return@mapIndexedNotNull null
            reference.trim()
                .takeIf { it.startsWith("lien:") }
                ?.let { AnimeSamaEpisode(number = index + 1, reference = it) }
        }
        .toList()

internal fun parseAnimeSamaEpisodeReferencesFromHtml(html: String): List<AnimeSamaEpisode> {
    val rawEpisodes = Regex(
        """var\s+eps1\s*=\s*\[(.*?)\];""",
        RegexOption.DOT_MATCHES_ALL,
    ).find(html)
        ?.groupValues
        ?.getOrNull(1)
        .orEmpty()
    return parseAnimeSamaEpisodeReferences(rawEpisodes)
}

internal fun parseAnimeSamaCatalogSeasons(
    document: Document,
    slug: String,
    detailUrl: String,
): List<AnimeSamaSeason> {
    val panelSeasons = Regex(
        """panneauAnime\s*\(\s*["']([^"']+)["']\s*,\s*["']([^"']+)["']\s*\)""",
        RegexOption.IGNORE_CASE,
    ).findAll(document.html())
        .mapNotNull { match ->
            val name = match.groupValues[1].trim()
            val path = match.groupValues[2].trim().trim('/')
            val language = Regex("/(vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)$", RegexOption.IGNORE_CASE)
                .find(path)
                ?.groupValues
                ?.getOrNull(1)
                ?.uppercase()
                ?: return@mapNotNull null
            val route = path.substringBeforeLast('/')
            if (route.startsWith("scan", ignoreCase = true)) {
                return@mapNotNull null
            }
            val url = runCatching {
                URI(normalizeAnimeSamaDetailUrl(detailUrl, slug) ?: return@runCatching null)
                    .resolve("$path/")
                    .toString()
            }.getOrNull() ?: return@mapNotNull null
            val uri = runCatching { URI(url) }.getOrNull() ?: return@mapNotNull null
            if (uri.scheme != "https" ||
                uri.host?.lowercase() !in setOf("anime-sama.tv", "www.anime-sama.tv") ||
                "/catalogue/$slug/" !in uri.path.lowercase()
            ) {
                return@mapNotNull null
            }
            val contentType = when {
                route.startsWith("film", ignoreCase = true) -> "Film"
                route.startsWith("oav", ignoreCase = true) -> "OAV"
                else -> "Série"
            }
            val seasonNumber = Regex("""(?:^|/)saison(\d+)(?:/|$)""", RegexOption.IGNORE_CASE)
                .find(path)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
            AnimeSamaSeason(
                name = name,
                url = url,
                language = language,
                contentType = contentType,
                seasonNumber = seasonNumber,
            )
        }
        .toList()

    val linkedSeasons = document.select("a[href]")
        .mapNotNull { link ->
            val url = link.absUrl("href").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            val lowerUrl = url.lowercase()
            if ("/scan/" in lowerUrl ||
                !(
                    lowerUrl.contains("/$slug/saison") ||
                        lowerUrl.contains("/$slug/film") ||
                        lowerUrl.contains("/$slug/oav")
                    )
            ) {
                return@mapNotNull null
            }

            val contentType = when {
                "/film/" in lowerUrl -> "Film"
                "/oav/" in lowerUrl -> "OAV"
                else -> "Série"
            }
            val path = runCatching { URI(url).path }.getOrNull().orEmpty()
            val seasonNumber = Regex("/saison(\\d+)(?:/|$)", RegexOption.IGNORE_CASE)
                .find(path)
                ?.groupValues
                ?.getOrNull(1)
                ?.toIntOrNull()
            val name = link.text().trim().ifBlank {
                when {
                    contentType == "Film" -> "Film"
                    contentType == "OAV" -> "OAV"
                    seasonNumber != null -> "Saison $seasonNumber"
                    else -> return@mapNotNull null
                }
            }
            val language = Regex("/(vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)(?:/|$)")
                .find(lowerUrl)
                ?.groupValues
                ?.getOrNull(1)
                ?.uppercase()
                ?: "Inconnue"

            AnimeSamaSeason(
                name = name,
                url = url,
                language = language,
                contentType = contentType,
                seasonNumber = seasonNumber,
            )
        }
        .distinctBy { it.url }
    return (panelSeasons + linkedSeasons)
        .distinctBy { it.url }
}

internal fun parseAnimeSamaLanguageUrls(document: Document): Map<String, String> =
    document.select(".ct-langues a[href]")
        .mapNotNull { link ->
            val label = link.selectFirst("span")?.text()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: link.text().trim()
            val language = catalogVersionOption(label) ?: return@mapNotNull null
            val url = link.absUrl("href").takeIf { it.isNotBlank() }
                ?: return@mapNotNull null
            if (!isAnimeSamaCatalogUrl(url)) return@mapNotNull null
            language to url
        }
        .distinctBy { it.first }
        .toMap(LinkedHashMap())

internal fun parseAnimeSamaSeasonOptions(document: Document): List<AnimeSamaSeason> =
    document.select("select.ct-select-saison option, select[aria-label=Changer de saison] option")
        .mapNotNull { option ->
            val href = option.absUrl("value").ifBlank {
                option.attr("value").trim()
            }
            val name = option.text().trim()
            val lowerHref = href.lowercase()
            val lowerName = name.lowercase()
            if (href.isBlank() ||
                !isAnimeSamaCatalogUrl(href) ||
                name.isBlank() ||
                "/scan/" in lowerHref ||
                "scan" in lowerName
            ) {
                null
            } else {
                val contentType = when {
                    "/film/" in lowerHref || lowerName.startsWith("film") -> "Film"
                    "/oav/" in lowerHref || lowerName.startsWith("oav") -> "OAV"
                    else -> "Série"
                }
                val language = Regex("/(vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)(?:/|$)")
                    .find(lowerHref)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.uppercase()
                    ?: "Inconnue"
                AnimeSamaSeason(
                    name = name,
                    url = href,
                    language = language,
                    contentType = contentType,
                    seasonNumber = Regex("/saison(\\d+)(?:/|$)", RegexOption.IGNORE_CASE)
                        .find(lowerHref)
                        ?.groupValues
                        ?.getOrNull(1)
                        ?.toIntOrNull(),
                )
            }
        }
        .distinctBy { it.url }
        .take(40)

internal fun isAnimeSamaCatalogUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return uri.scheme == "https" &&
        uri.host?.lowercase() in setOf("anime-sama.tv", "www.anime-sama.tv") &&
        uri.path.startsWith("/catalogue/")
}

internal fun filterAnimeSamaSeasonsForLanguage(
    seasons: List<AnimeSamaSeason>,
    requestedLanguage: String,
): List<AnimeSamaSeason> =
    seasons.filter { catalogVersionOption(it.language) == requestedLanguage }
