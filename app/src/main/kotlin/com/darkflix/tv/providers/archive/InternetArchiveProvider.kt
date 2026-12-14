package com.darkflix.tv.providers.archive

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/**
 * Public-domain films, documentaries and cartoons from archive.org, through its official
 * `advancedsearch.php` and `/metadata/{identifier}` APIs (no key, no account).
 *
 * Content is restricted to public-domain `mediatype:movies` inside [ArchiveCollections]: `feature_films`
 * (movies), `classic_cartoons` + `animationandcartoons` (cartoons) and `subject:documentary` items of the
 * film collections (archive.org has no dedicated documentary collection). Streams are the item's MP4 derivatives served as progressive downloads.
 *
 * @param baseUrl overridable for tests only; production always uses https://archive.org.
 */
class InternetArchiveProvider(
    private val context: ProviderContext,
    private val baseUrl: String = "https://archive.org",
) : MediaProvider {
    override val info: ProviderInfo = ProviderInfo(
        id = ARCHIVE_PROVIDER_ID,
        displayName = "Internet Archive",
        capabilities = setOf(
            ProviderCapability.SEARCH,
            ProviderCapability.CATALOG,
            ProviderCapability.METADATA,
            ProviderCapability.STREAMS,
        ),
        supportedTypes = setOf(MediaType.MOVIE, MediaType.DOCUMENTARY, MediaType.CARTOON),
        metadataPriority = 10,
        description = "Films, documentaires et dessins animés du domaine public (archive.org). Aucune clé requise.",
    )

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
        val scope = scopeFor(types)
        val terms = sanitizeTerms(query)
        if (scope.isEmpty() || terms.isEmpty()) return ProviderResult.Success(emptyList())
        val title = "title:(${terms.joinToString(" AND ")})"
        return searchDocs("$title AND (${scope.joinToString(" OR ")})", page = 1)
    }

    override suspend fun catalog(section: CatalogSection, page: Int): ProviderResult<List<Media>> {
        val clause = when (section) {
            CatalogSection.MOVIES, CatalogSection.TRENDING -> ArchiveCollections.MOVIE_CLAUSE
            CatalogSection.CARTOONS -> ArchiveCollections.CARTOON_CLAUSE
            CatalogSection.DOCUMENTARIES -> ArchiveCollections.DOCUMENTARY_CLAUSE
            else -> return ProviderResult.Success(emptyList())
        }
        return searchDocs(clause, page.coerceAtLeast(1))
    }

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> {
        if (ref.providerId != ARCHIVE_PROVIDER_ID) return ProviderResult.Failure(ProviderError.NotFound())
        return when (val result = fetchMetadata(ref.itemId)) {
            is ProviderResult.Success -> {
                val fields = result.value.asObject()?.get("metadata").asObject()
                    ?: return ProviderResult.Failure(ProviderError.NotFound())
                mediaFrom(baseUrl, fields, ref.itemId)?.let { ProviderResult.Success(it) }
                    ?: ProviderResult.Failure(ProviderError.Parsing())
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    /** Only Internet Archive items resolve to streams: no title matching, so other providers' titles return nothing. */
    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
        val ref = request.ref?.takeIf { it.providerId == ARCHIVE_PROVIDER_ID }
            ?: return ProviderResult.Success(emptyList())
        return when (val result = fetchMetadata(ref.itemId)) {
            is ProviderResult.Success -> {
                val root = result.value.asObject()
                if (root?.get("is_dark").text() == "true") return ProviderResult.Success(emptyList())
                val files = root?.get("files") as? JsonArray ?: JsonArray(emptyList())
                val subtitles = subtitlesFromFiles(baseUrl, ref.itemId, files)
                ProviderResult.Success(streamsFromFiles(baseUrl, ref.itemId, files, subtitles))
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    private suspend fun searchDocs(clause: String, page: Int): ProviderResult<List<Media>> {
        val full = "${ArchiveCollections.BASE_FILTER} AND $clause"
        val url = endpoint("advancedsearch.php") {
            addQueryParameter("q", full)
            listOf("identifier", "title", "year", "date", "description", "subject", "downloads", "collection")
                .forEach { addQueryParameter("fl[]", it) }
            addQueryParameter("sort[]", "downloads desc")
            addQueryParameter("rows", PAGE_SIZE.toString())
            addQueryParameter("page", page.toString())
            addQueryParameter("output", "json")
        } ?: return ProviderResult.Failure(ProviderError.Unknown())
        return when (val result = get(url)) {
            is ProviderResult.Success -> {
                val docs = result.value.asObject()?.get("response").asObject()?.get("docs") as? JsonArray
                    ?: return ProviderResult.Failure(ProviderError.Parsing())
                ProviderResult.Success(
                    docs.mapNotNull { doc ->
                        val fields = doc.asObject() ?: return@mapNotNull null
                        val id = fields["identifier"].text() ?: return@mapNotNull null
                        mediaFrom(baseUrl, fields, id)
                    },
                )
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    private suspend fun fetchMetadata(identifier: String): ProviderResult<JsonElement> {
        if (identifier.isBlank()) return ProviderResult.Failure(ProviderError.NotFound())
        val url = endpoint("metadata") { addPathSegment(identifier) }
            ?: return ProviderResult.Failure(ProviderError.Unknown())
        return when (val result = get(url)) {
            is ProviderResult.Success ->
                // An unknown identifier answers 200 with "{}".
                if (result.value.asObject()?.isEmpty() != false) {
                    ProviderResult.Failure(ProviderError.NotFound())
                } else {
                    result
                }
            else -> result
        }
    }

    private suspend fun get(url: HttpUrl): ProviderResult<JsonElement> =
        context.httpClient.fetchJson(Request.Builder().url(url).header("Accept", "application/json").build(), context.json)

    private fun endpoint(path: String, build: HttpUrl.Builder.() -> Unit): HttpUrl? =
        baseUrl.toHttpUrlOrNull()?.newBuilder()?.addPathSegment(path)?.apply(build)?.build()

    private fun scopeFor(types: Set<MediaType>): List<String> = buildList {
        if (MediaType.MOVIE in types) add(ArchiveCollections.MOVIE_CLAUSE)
        if (MediaType.CARTOON in types) add(ArchiveCollections.CARTOON_CLAUSE)
        if (MediaType.DOCUMENTARY in types) add(ArchiveCollections.DOCUMENTARY_CLAUSE)
    }

    private companion object {
        const val PAGE_SIZE = 30
        val RESERVED = setOf("AND", "OR", "NOT", "TO")

        /** Removes Lucene syntax characters and operators so user text can never break the query. */
        fun sanitizeTerms(query: String): List<String> =
            query.replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .split(Regex("\\s+"))
                .filter { it.isNotEmpty() && it.uppercase() !in RESERVED }
                .take(8)
    }
}
