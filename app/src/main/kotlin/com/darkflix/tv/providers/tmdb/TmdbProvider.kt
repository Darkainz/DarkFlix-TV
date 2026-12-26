package com.darkflix.tv.providers.tmdb

import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.SynopsisSelector
import com.darkflix.tv.provider.map
import com.darkflix.tv.core.ContentLanguage
import kotlinx.serialization.json.Json

/**
 * TMDB (api.themoviedb.org/3) catalogue and metadata provider, in the app language ([ProviderContext.language]:
 * fr-FR / region FR by default, en-US / US in English). TMDB's own cache keys hold every parameter, the
 * language included, so texts cached in one language are never served in another.
 *
 * Without a read access token every operation returns [ProviderResult.Unsupported], silently.
 * This product uses the TMDB API but is not endorsed or certified by TMDB.
 */
class TmdbProvider internal constructor(
    private val context: ProviderContext,
    baseUrl: String,
) : MediaProvider {

    constructor(context: ProviderContext) : this(context, DEFAULT_BASE_URL)

    override val info: ProviderInfo = ProviderInfo(
        id = TmdbMapper.PROVIDER_ID,
        displayName = "TMDB",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.CATALOG, ProviderCapability.METADATA),
        supportedTypes = MediaType.entries.toSet(),
        metadataPriority = 100,
        description = "Catalogue et métadonnées (affiches, casting, saisons). Ce produit utilise l’API TMDB " +
            "mais n’est ni approuvé ni certifié par TMDB. Nécessite un jeton de lecture.",
        descriptionKey = Texts.provider_tmdb_description,
        configFields = listOf(
            ProviderConfigField(
                "readAccessToken", "Jeton de lecture TMDB (v4)", secret = true, hint = "Saisi dans l’application, stocké chiffré",
                labelKey = Texts.provider_tmdb_token, hintKey = Texts.provider_tmdb_token_hint,
            ),
        ),
    )

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val api = TmdbApi(context.httpClient, lenientJson, context.cache, baseUrl)

    private fun token(): String? =
        context.config(TmdbMapper.PROVIDER_ID, "readAccessToken")?.trim()?.takeIf { it.isNotEmpty() }

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
        val token = token() ?: return ProviderResult.Unsupported
        val text = query.trim()
        if (text.isEmpty()) return ProviderResult.Success(emptyList())
        val params = base() + mapOf("query" to text, "include_adult" to "false", "page" to "1")
        return api.get("search/multi", params, token, SEARCH_TTL, TmdbPage.serializer())
            .map { page -> toMedia(page, fallback = null).filter { it.type in types } }
    }

    override suspend fun catalog(section: CatalogSection, page: Int): ProviderResult<List<Media>> {
        val token = token() ?: return ProviderResult.Unsupported
        val p = page.coerceAtLeast(1).toString()
        return when (section) {
            CatalogSection.TRENDING -> list("trending/all/week", base() + ("page" to p), token, null)
            CatalogSection.MOVIES -> list("movie/popular", regional(p), token, TmdbKind.MOVIE)
            CatalogSection.SERIES -> list("tv/popular", regional(p), token, TmdbKind.TV)
            CatalogSection.NEW_RELEASES -> newReleases(regional(p), token)
            CatalogSection.ANIME -> list(
                "discover/tv",
                base() + mapOf("with_genres" to "16", "with_original_language" to "ja", "sort_by" to "popularity.desc", "page" to p),
                token, TmdbKind.TV,
            )
            CatalogSection.DOCUMENTARIES -> list(
                "discover/movie",
                regional(p) + mapOf("with_genres" to "99", "sort_by" to "popularity.desc"),
                token, TmdbKind.MOVIE,
            )
            // TMDB has no "without_original_language" filter: Japanese animation is dropped client-side.
            CatalogSection.CARTOONS -> list(
                "discover/movie",
                regional(p) + mapOf("with_genres" to "16", "sort_by" to "popularity.desc"),
                token, TmdbKind.MOVIE,
            ).map { items -> items.filter { it.type == MediaType.CARTOON } }
        }
    }

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> {
        val token = token() ?: return ProviderResult.Unsupported
        val (kind, id) = parseRef(ref) ?: return notFound()
        val params = base() + ("append_to_response" to "credits,external_ids")
        return when (val result = api.get("${kind.path}/$id", params, token, DETAILS_TTL, TmdbTitle.serializer())) {
            is ProviderResult.Success -> {
                val language = context.language()
                val media = TmdbMapper.toMedia(result.value, kind, includeDetails = true, overviewLanguage = language.code)
                    ?: return notFound()
                ProviderResult.Success(withFallbackOverviewIfMissing(media, result.value, kind, id, token, language))
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }
    }

    /**
     * TMDB returns an empty overview when a title has no translation in the app language. This is the
     * only place that asks again: one extra request per fallback language (English after French),
     * details only, keeping every field of the app language (title, genres, cast...). Any failure of an
     * extra request keeps the result as is.
     */
    private suspend fun withFallbackOverviewIfMissing(
        media: Media,
        localized: TmdbTitle,
        kind: TmdbKind,
        id: Int,
        token: String,
        language: ContentLanguage,
    ): Media {
        if (!localized.overview.isNullOrBlank()) return media
        for (fallback in language.fallbackTmdbLanguages) {
            val overview = (api.get("${kind.path}/$id", mapOf("language" to fallback), token, DETAILS_TTL, TmdbTitle.serializer())
                as? ProviderResult.Success)?.value?.overview?.trim()
            if (SynopsisSelector.isUsable(overview)) {
                return media.copy(synopsis = overview.orEmpty(), synopsisLanguage = fallback.substringBefore('-'))
            }
        }
        return media
    }

    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> {
        val token = token() ?: return ProviderResult.Unsupported
        val (kind, id) = parseRef(ref) ?: return notFound()
        if (kind != TmdbKind.TV) return notFound()
        val number = season.sourceSeasonNumber ?: season.number
        return api.get("tv/$id/season/$number", base(), token, DETAILS_TTL, TmdbSeasonDetails.serializer())
            .map { details ->
                details.episodes.sortedBy { it.episodeNumber }.map { TmdbMapper.toEpisode(it, season) }
            }
    }

    private suspend fun list(
        path: String,
        params: Map<String, String>,
        token: String,
        fallback: TmdbKind?,
    ): ProviderResult<List<Media>> =
        api.get(path, params, token, LIST_TTL, TmdbPage.serializer()).map { toMedia(it, fallback) }

    /** Movies in theatres and series on air, interleaved. One failing half does not hide the other. */
    private suspend fun newReleases(params: Map<String, String>, token: String): ProviderResult<List<Media>> {
        val movies = list("movie/now_playing", params, token, TmdbKind.MOVIE)
        val shows = list("tv/on_the_air", params, token, TmdbKind.TV)
        return when {
            movies is ProviderResult.Success && shows is ProviderResult.Success ->
                ProviderResult.Success(TmdbMapper.interleave(movies.value, shows.value).distinctBy { it.id })
            movies is ProviderResult.Success -> movies
            shows is ProviderResult.Success -> shows
            else -> movies
        }
    }

    private fun toMedia(page: TmdbPage, fallback: TmdbKind?): List<Media> =
        page.results.mapNotNull { item ->
            TmdbMapper.kindOf(item, fallback)?.let { TmdbMapper.toMedia(item, it, overviewLanguage = context.language().code) }
        }.distinctBy { it.id }

    private fun parseRef(ref: ProviderRef): Pair<TmdbKind, Int>? {
        if (ref.providerId != TmdbMapper.PROVIDER_ID) return null
        val kind = TmdbKind.fromPath(ref.itemId.substringBefore(':', "")) ?: return null
        val id = ref.itemId.substringAfter(':', "").toIntOrNull() ?: return null
        return kind to id
    }

    private fun notFound() = ProviderResult.Failure(ProviderError.NotFound())

    private fun base(): Map<String, String> = mapOf("language" to context.language().tmdbLanguage)

    private fun regional(page: String): Map<String, String> =
        base() + mapOf("region" to context.language().region, "page" to page)

    private companion object {
        const val DEFAULT_BASE_URL = "https://api.themoviedb.org/3"
        const val SEARCH_TTL = 30 * 60_000L
        const val LIST_TTL = 6 * 3_600_000L
        const val DETAILS_TTL = 24 * 3_600_000L
    }
}
