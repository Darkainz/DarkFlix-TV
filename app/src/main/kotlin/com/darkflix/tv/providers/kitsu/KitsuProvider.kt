package com.darkflix.tv.providers.kitsu

import com.darkflix.tv.R
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.map
import kotlinx.serialization.json.Json

/**
 * Kitsu (kitsu.io/api/edge, JSON:API, no key) anime catalogue and metadata provider.
 * Each anime exposes a single season whose episodes load on demand (capped at [MAX_EPISODES]).
 */
class KitsuProvider internal constructor(
    private val context: ProviderContext,
    baseUrl: String,
) : MediaProvider {

    constructor(context: ProviderContext) : this(context, DEFAULT_BASE_URL)

    override val info: ProviderInfo = ProviderInfo(
        id = KitsuMapper.PROVIDER_ID,
        displayName = "Kitsu",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.CATALOG, ProviderCapability.METADATA),
        supportedTypes = setOf(MediaType.ANIME),
        metadataPriority = 80,
        description = "Catalogue et métadonnées d’animes (kitsu.io). Aucune clé requise.",
        descriptionRes = R.string.provider_kitsu_description,
    )

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val api = KitsuApi(context.httpClient, lenientJson, context.cache, baseUrl)

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
        if (MediaType.ANIME !in types) return ProviderResult.Success(emptyList())
        val text = query.trim()
        if (text.isEmpty()) return ProviderResult.Success(emptyList())
        return list("anime", mapOf("filter[text]" to text, "page[limit]" to "$PAGE_SIZE"), SEARCH_TTL)
    }

    override suspend fun catalog(section: CatalogSection, page: Int): ProviderResult<List<Media>> {
        val p = page.coerceAtLeast(1)
        return when (section) {
            // The trending endpoint has no pagination: only the first page exists.
            CatalogSection.TRENDING ->
                if (p > 1) ProviderResult.Success(emptyList())
                else list("trending/anime", mapOf("limit" to "$PAGE_SIZE"), LIST_TTL)
            CatalogSection.ANIME -> list(
                "anime",
                mapOf("sort" to "popularityRank", "page[limit]" to "$PAGE_SIZE", "page[offset]" to "${(p - 1) * PAGE_SIZE}"),
                LIST_TTL,
            )
            else -> ProviderResult.Unsupported
        }
    }

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> {
        val id = animeId(ref) ?: return ProviderResult.Failure(ProviderError.NotFound())
        return when (val result = api.get("anime/$id", mapOf("include" to "categories"), DETAILS_TTL, KitsuSingleDocument.serializer())) {
            is ProviderResult.Success -> {
                val categories = result.value.included
                    .filter { it.type == "categories" }
                    .mapNotNull { it.attributes.title?.takeIf(String::isNotBlank) }
                KitsuMapper.toMedia(result.value.data, categories, withSeason = true, language = context.language().code)
                    ?.let { ProviderResult.Success(it) }
                    ?: ProviderResult.Failure(ProviderError.NotFound())
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> {
        val id = animeId(ref) ?: return ProviderResult.Failure(ProviderError.NotFound())
        val episodes = mutableListOf<Episode>()
        var offset = 0
        while (episodes.size < MAX_EPISODES) {
            val params = mapOf("page[limit]" to "$EPISODES_PAGE_SIZE", "page[offset]" to "$offset", "sort" to "number")
            val document = when (val r = api.get("anime/$id/episodes", params, DETAILS_TTL, KitsuDocument.serializer())) {
                is ProviderResult.Success -> r.value
                // Keep what was loaded if a later page fails.
                is ProviderResult.Failure -> return if (episodes.isEmpty()) r else ProviderResult.Success(episodes)
                ProviderResult.Unsupported -> return ProviderResult.Unsupported
            }
            if (document.data.isEmpty()) break
            document.data.mapNotNullTo(episodes) { KitsuMapper.toEpisode(it, season, context.language().code) }
            if (document.links?.next == null) break
            offset += EPISODES_PAGE_SIZE
        }
        return ProviderResult.Success(episodes.distinctBy { it.number }.sortedBy { it.number }.take(MAX_EPISODES))
    }

    private suspend fun list(path: String, params: Map<String, String>, ttl: Long): ProviderResult<List<Media>> =
        api.get(path, params, ttl, KitsuDocument.serializer()).map { doc ->
            doc.data.mapNotNull { KitsuMapper.toMedia(it, language = context.language().code) }.distinctBy { it.id }
        }

    private fun animeId(ref: ProviderRef): String? =
        ref.itemId.takeIf { ref.providerId == KitsuMapper.PROVIDER_ID && it.isNotEmpty() && it.all(Char::isDigit) }

    private companion object {
        const val DEFAULT_BASE_URL = "https://kitsu.io/api/edge"
        const val PAGE_SIZE = 20
        const val EPISODES_PAGE_SIZE = 20
        const val MAX_EPISODES = 500
        const val SEARCH_TTL = 30 * 60_000L
        const val LIST_TTL = 6 * 3_600_000L
        const val DETAILS_TTL = 24 * 3_600_000L
    }
}
