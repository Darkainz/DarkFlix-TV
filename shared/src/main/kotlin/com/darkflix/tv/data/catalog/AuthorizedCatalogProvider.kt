package com.darkflix.tv.data.catalog

import com.darkflix.tv.core.AppLog
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.catalogVersionOption
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.net.URI
import java.io.IOException
import java.util.Locale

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
    /** The other names a search result lists under its heading (romaji, English, later seasons). */
    val alternativeTitles: List<String> = emptyList(),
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

/** A catalogue page found directly from its slug, with the details already read from it. */
data class AnimeSamaSlugMatch(
    val entry: AnimeSamaSearchEntry,
    val details: AnimeSamaDetails,
)

interface AnimeSamaCatalogSearchSource {
    suspend fun search(query: String): List<AnimeSamaSearchEntry>
    suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails?

    /**
     * Looks the anime up by its hyphenated catalogue slug (`beast-tamer`) instead of the site search, which is
     * sometimes unreliable. Null when the slug is invalid, the page does not exist or lists no episode.
     */
    suspend fun findBySlug(slug: String): AnimeSamaSlugMatch? = null
}

/** What the DarkFlix provider needs from the site: search/details plus episode and language pages. */
interface AnimeSamaCatalogSource : AnimeSamaCatalogSearchSource {
    suspend fun getEpisodes(seasonUrl: String): List<AnimeSamaEpisode>
    suspend fun getSeasonsForLanguage(languageUrl: String): List<AnimeSamaSeason>
}

class AnimeSamaHtmlConnector(
    private val httpClient: AnimeSamaHttpClient = AnimeSamaHttpClient(),
) : AnimeSamaCatalogSource {
    /** The active host is read for every call: it can change while the app runs. */
    private val baseUrl: String get() = "https://$activeAnimeSamaHost"

    override suspend fun search(query: String): List<AnimeSamaSearchEntry> {
        if (query.trim().length < 2) return emptyList()
        val base = baseUrl
        val html = httpClient.postForm(
            "$base/template-php/defaut/fetch.php",
            mapOf("query" to query.trim()),
        ) ?: throw IOException("Anime-Sama returned no search response.")
        if (html.isBlank()) {
            AppLog.warn("AnimeSama", "Empty search response")
            throw IOException("Anime-Sama returned an empty search response.")
        }
        return parseAnimeSamaSearchResults(html, baseUrl)
    }

    override suspend fun findBySlug(slug: String): AnimeSamaSlugMatch? {
        val normalizedSlug = slug.trim('/').lowercase(Locale.ROOT)
        if (!SLUG_PATTERN.matches(normalizedSlug)) return null

        val requestedUrl = "$baseUrl/catalogue/$normalizedSlug/"
        val detailHtml = try {
            httpClient.getCatalog(requestedUrl)?.takeIf(String::isNotBlank)
        } catch (notFound: AnimeSamaHttpException) {
            if (notFound.statusCode == 404) return null
            throw notFound
        } ?: return null
        // The request may have moved the active host: the URL kept is the one on the host now in use.
        val detailUrl = normalizeAnimeSamaDetailUrl(requestedUrl, normalizedSlug) ?: return null
        val document = Jsoup.parse(detailHtml, detailUrl)
        val title = animeSamaPageTitle(document)
        if (title.isBlank() || title.equals("Anime-Sama", ignoreCase = true)) return null

        val entry = AnimeSamaSearchEntry(
            slug = normalizedSlug,
            title = title,
            detailUrl = detailUrl,
            posterUrl = document.selectFirst("meta[property=og:image]")
                ?.attr("content")
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") },
        )
        val details = getDetailsFromPage(entry, detailUrl, detailHtml) ?: return null
        return details.takeIf { it.hasCatalogEpisodes }?.let { AnimeSamaSlugMatch(entry, it) }
    }

    suspend fun getHomepageEntries(): List<AnimeSamaSearchEntry> =
        search("")

    override suspend fun getEpisodes(seasonUrl: String): List<AnimeSamaEpisode> {
        val html = httpClient.getCatalogCached(seasonUrl)
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Anime-Sama returned an empty season page.")
        return parseAnimeSamaEpisodeReferencesFromHtml(html)
    }

    override suspend fun getSeasonsForLanguage(languageUrl: String): List<AnimeSamaSeason> {
        val normalizedUrl = requireNotNull(normalizeAnimeSamaSeasonLanguageUrl(languageUrl)) {
            "Language page must be an Anime-Sama catalogue season URL."
        }
        val html = httpClient.getCatalogCached(normalizedUrl) ?: return emptyList()
        if (html.isBlank()) throw IOException("Anime-Sama returned an empty language page.")
        val document = Jsoup.parse(html, normalizedUrl)
        return parseAnimeSamaSeasonOptions(document)
    }

    override suspend fun getDetails(entry: AnimeSamaSearchEntry): AnimeSamaDetails? {
        val detailUrl = normalizeAnimeSamaDetailUrl(entry.detailUrl, entry.slug) ?: return null
        val detailHtml = httpClient.getCatalog(detailUrl)
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("Anime-Sama returned an empty anime page.")
        return getDetailsFromPage(entry, detailUrl, detailHtml)
    }

    private suspend fun getDetailsFromPage(
        entry: AnimeSamaSearchEntry,
        detailUrl: String,
        detailHtml: String,
    ): AnimeSamaDetails? {
        val document = runCatching {
            Jsoup.parse(detailHtml, detailUrl)
        }.getOrNull() ?: return null

        val title = animeSamaPageTitle(document).ifBlank { entry.title }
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

    private companion object {
        val SLUG_PATTERN = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    }

    private suspend fun loadSeasonHtml(url: String): String? {
        return try {
            httpClient.getCatalogCached(url)
                ?.takeIf { it.isNotBlank() }
                ?: throw IOException("Anime-Sama returned an empty season page.")
        } catch (notFound: AnimeSamaHttpException) {
            if (notFound.statusCode == 404) null else throw notFound
        }
    }
}

/**
 * Title of an Anime-Sama catalogue page. The pages carry no `og:title`, and Jsoup does not always report their
 * `<title>` through [Document.title], so the document is searched for it: `og:title`, then a `<title>` naming the
 * site, then the page heading.
 */
internal fun animeSamaPageTitle(document: Document): String =
    document.selectFirst("meta[property=og:title]")?.attr("content")?.cleanAnimeSamaTitle()?.takeIf { it.isNotBlank() }
        ?: document.select("title").asSequence()
            .map { it.text().trim() }
            .firstOrNull { it.contains("Anime-Sama", ignoreCase = true) }
            ?.cleanAnimeSamaTitle()
            ?.takeIf { it.isNotBlank() }
        ?: document.selectFirst("h1")?.text()?.trim()?.takeIf { it.isNotBlank() }
        ?: ""

/** Drops the site suffix of a page title ("Beast Tamer | Anime-Sama - Catalogue" gives "Beast Tamer"). */
internal fun String.cleanAnimeSamaTitle(): String =
    replace(Regex("""\s*(?:\||-)\s*Anime-Sama.*$""", RegexOption.IGNORE_CASE), "").trim()

internal fun normalizeAnimeSamaDetailUrl(url: String, slug: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val expectedPath = "/catalogue/${slug.trim('/')}"
    if (!isAnimeSamaSiteUrl(url) ||
        !uri.path.trimEnd('/').equals(expectedPath, ignoreCase = true)
    ) {
        return null
    }
    return runCatching {
        URI("https", null, activeAnimeSamaHost, -1, "$expectedPath/", null, null).toASCIIString()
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

/**
 * Reads the entries of a search response. Nothing is filtered by the query here: the site also matches
 * alternate titles, and [com.darkflix.tv.data.search.AnimeSearchRepository] ranks the entries against the
 * titles Kitsu knows.
 */
internal fun parseAnimeSamaSearchResults(
    html: String,
    baseUrl: String,
): List<AnimeSamaSearchEntry> {
    val document = Jsoup.parse(html, baseUrl)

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
            if (!isAnimeSamaHost(uri.host)) return@mapNotNull null

            val pathParts = uri.path.split("/").filter { it.isNotEmpty() }
            val catalogueIndex = pathParts.indexOf("catalogue")
            val slug = pathParts.getOrNull(catalogueIndex + 1)?.trim().orEmpty()
            if (slug.isEmpty()) return@mapNotNull null

            val detailUrl = normalizeAnimeSamaDetailUrl(absoluteUrl, slug)
                ?: return@mapNotNull null
            val posterUrl = link.selectFirst("img[src]")
                ?.absUrl("src")
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            val alternativeTitles = link.selectFirst(".asn-search-result-subtitle")
                ?.text()
                .orEmpty()
                .split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)

            AnimeSamaSearchEntry(
                slug = slug,
                title = title,
                detailUrl = detailUrl,
                posterUrl = posterUrl,
                alternativeTitles = alternativeTitles,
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
    val scriptSource = stripJavaScriptComments(
        document.select("script").joinToString("\n") { it.data() },
    )
    val panelSeasons = Regex(
        """panneauAnime\s*\(\s*["']([^"']+)["']\s*,\s*["']([^"']+)["']\s*\)""",
        RegexOption.IGNORE_CASE,
    ).findAll(scriptSource)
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
            if (!isAnimeSamaSiteUrl(url) ||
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
            val canonicalUrl = normalizeAnimeSamaSeasonLanguageUrl(url) ?: return@mapNotNull null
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
                url = canonicalUrl,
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
            val canonicalUrl = normalizeAnimeSamaSeasonLanguageUrl(url) ?: return@mapNotNull null
            language to canonicalUrl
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
                name.isBlank() ||
                "/scan/" in lowerHref ||
                "scan" in lowerName
            ) {
                null
            } else {
                val canonicalUrl = normalizeAnimeSamaSeasonLanguageUrl(href) ?: return@mapNotNull null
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
                    url = canonicalUrl,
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

/**
 * Canonical form of a season page URL: HTTPS on the active host (an alias or a former host is rewritten) and a
 * catalogue route `/catalogue/<slug>/<saisonN|film|oav>/<version>/` with a trailing slash. Without a single
 * form, the same page reached with and without the slash would be two seasons. Null for anything else.
 */
internal fun normalizeAnimeSamaSeasonLanguageUrl(url: String): String? {
    val canonical = normalizeAnimeSamaSiteUrl(url) ?: return null
    val path = runCatching { URI(canonical).path }.getOrNull()?.trimEnd('/') ?: return null
    if (!SEASON_ROUTE.matches(path)) return null
    return "https://$activeAnimeSamaHost$path/"
}

private val SEASON_ROUTE = Regex(
    """/catalogue/[^/]+/(?:saison\d+|film|oav)/(?:vostfr|vf1|vf2|vf|va|vj|var|vkr|vcn|vqc)""",
    RegexOption.IGNORE_CASE,
)

/**
 * Blanks out JavaScript comments (keeping line breaks and string literals) so that a commented-out template
 * such as `/* panneauAnime("nom", "saison1/vostfr"); */` is not read as a real season declaration.
 */
internal fun stripJavaScriptComments(source: String): String {
    val output = StringBuilder(source.length)
    var quote: Char? = null
    var escaped = false
    var lineComment = false
    var blockComment = false
    var index = 0

    while (index < source.length) {
        val current = source[index]
        val next = source.getOrNull(index + 1)

        when {
            lineComment -> {
                if (current == '\n' || current == '\r') {
                    lineComment = false
                    output.append(current)
                } else {
                    output.append(' ')
                }
            }
            blockComment -> {
                if (current == '*' && next == '/') {
                    output.append("  ")
                    blockComment = false
                    index++
                } else {
                    output.append(if (current == '\n' || current == '\r') current else ' ')
                }
            }
            quote != null -> {
                output.append(current)
                when {
                    escaped -> escaped = false
                    current == '\\' -> escaped = true
                    current == quote -> quote = null
                }
            }
            current == '\'' || current == '"' || current == '`' -> {
                quote = current
                output.append(current)
            }
            current == '/' && next == '/' -> {
                output.append("  ")
                lineComment = true
                index++
            }
            current == '/' && next == '*' -> {
                output.append("  ")
                blockComment = true
                index++
            }
            else -> output.append(current)
        }
        index++
    }

    return output.toString()
}

internal fun isAnimeSamaCatalogUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    return isAnimeSamaSiteUrl(url) && uri.path.startsWith("/catalogue/")
}

internal fun filterAnimeSamaSeasonsForLanguage(
    seasons: List<AnimeSamaSeason>,
    requestedLanguage: String,
): List<AnimeSamaSeason> =
    seasons.filter { catalogVersionOption(it.language) == requestedLanguage }
