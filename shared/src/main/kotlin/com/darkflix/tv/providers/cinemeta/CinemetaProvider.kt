package com.darkflix.tv.providers.cinemeta

import com.darkflix.tv.core.Texts
import com.darkflix.tv.providers.wikidata.NoFrenchTitles
import com.darkflix.tv.core.ContentLanguage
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
import com.darkflix.tv.providers.tmdb.TmdbMapper
import com.darkflix.tv.providers.wikidata.FrenchTitleSource
import com.darkflix.tv.providers.wikidata.WikidataFrenchTitles
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json

/**
 * Film and series catalogue for users without a TMDB token, from the public Cinemeta add-on (no key).
 *
 * It stands in for TMDB: while TMDB is enabled with a token, the ProviderManager does not ask it for rows,
 * searches or title matching, so the experience with a token is unchanged. It only describes titles and
 * never lists playable sources; its titles carry IMDb and, from lists and details, TMDB ids, which the
 * player sources use. Cinemeta writes in English: in French, titles are replaced by their French name
 * from Wikidata when one is known and genres are translated; synopses and episode titles stay in English.
 * In English nothing is looked up on Wikidata.
 */
class CinemetaProvider internal constructor(
    private val context: ProviderContext,
    baseUrl: String,
    private val frenchTitles: FrenchTitleSource,
) : MediaProvider {

    constructor(context: ProviderContext) : this(context, DEFAULT_BASE_URL, WikidataFrenchTitles(context))

    override val info: ProviderInfo = ProviderInfo(
        id = CinemetaMapper.PROVIDER_ID,
        displayName = "Cinemeta",
        capabilities = setOf(ProviderCapability.SEARCH, ProviderCapability.CATALOG, ProviderCapability.METADATA),
        supportedTypes = setOf(MediaType.MOVIE, MediaType.SERIES, MediaType.DOCUMENTARY, MediaType.CARTOON, MediaType.ANIME),
        metadataPriority = 60,
        description = "Catalogue de films et séries utilisé sans jeton TMDB. Aucune clé requise. Titres en " +
            "français quand Wikidata les connaît ; résumés et titres d’épisodes en anglais.",
        descriptionKey = Texts.provider_cinemeta_description,
        standsInFor = TmdbMapper.PROVIDER_ID,
    )

    private val lenientJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
    }
    private val api = CinemetaApi(context.httpClient, lenientJson, context.cache, baseUrl)

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
        val text = query.trim()
        if (text.isEmpty()) return ProviderResult.Success(emptyList())
        val kinds = buildList {
            if (types.any { it in FILM_TYPES }) add(CinemetaMapper.MOVIE)
            if (types.any { it in SERIES_TYPES }) add(CinemetaMapper.SERIES)
        }
        if (kinds.isEmpty()) return ProviderResult.Success(emptyList())
        return lists(kinds.map { listOf("catalog", it, "top", "search=$text.json") }, SEARCH_TTL, SEARCH_TITLE_WAIT_MILLIS)
            .mapItems { items -> items.filter { it.type in types } }
    }

    override suspend fun catalog(section: CatalogSection, page: Int): ProviderResult<List<Media>> {
        val skip = (page.coerceAtLeast(1) - 1) * PAGE_SIZE
        fun path(kind: String, catalog: String, genre: String? = null): List<String> {
            val extras = listOfNotNull(genre?.let { "genre=$it" }, "skip=$skip".takeIf { skip > 0 })
            return if (extras.isEmpty()) listOf("catalog", kind, "$catalog.json")
            else listOf("catalog", kind, catalog, extras.joinToString("&") + ".json")
        }
        val paths = when (section) {
            CatalogSection.TRENDING -> listOf(path(CinemetaMapper.MOVIE, "top"), path(CinemetaMapper.SERIES, "top"))
            CatalogSection.NEW_RELEASES -> listOf(path(CinemetaMapper.MOVIE, "year"), path(CinemetaMapper.SERIES, "year"))
            CatalogSection.MOVIES -> listOf(path(CinemetaMapper.MOVIE, "top"))
            CatalogSection.SERIES -> listOf(path(CinemetaMapper.SERIES, "top"))
            CatalogSection.DOCUMENTARIES -> listOf(path(CinemetaMapper.MOVIE, "top", "Documentary"))
            CatalogSection.CARTOONS -> listOf(path(CinemetaMapper.MOVIE, "top", "Animation"))
            // Kitsu and Anime-Sama already cover anime without a token.
            CatalogSection.ANIME -> return ProviderResult.Unsupported
        }
        val result = lists(paths, LIST_TTL, LIST_TITLE_WAIT_MILLIS)
        return if (section == CatalogSection.CARTOONS) result.mapItems { items -> items.filter { it.type == MediaType.CARTOON } } else result
    }

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> {
        val (kind, imdbId) = parseRef(ref) ?: return ProviderResult.Failure(ProviderError.NotFound())
        val document = when (val r = api.get(listOf("meta", kind, "$imdbId.json"), DETAILS_TTL, CinemetaMetaDocument.serializer())) {
            is ProviderResult.Success -> r.value
            is ProviderResult.Failure -> return r
            ProviderResult.Unsupported -> return ProviderResult.Unsupported
        }
        val meta = document.meta ?: return ProviderResult.Failure(ProviderError.NotFound())
        val language = context.language().code
        val french = titlesFor(language).frenchTitles(listOf(imdbId), DETAILS_TITLE_WAIT_MILLIS)[imdbId]
        return CinemetaMapper.toMedia(meta, french, withSeasons = true, language = language)
            ?.let { ProviderResult.Success(it) }
            ?: ProviderResult.Failure(ProviderError.NotFound())
    }

    /** Episodes come with the details: the season is read back from them (cached). */
    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> =
        when (val result = details(ref)) {
            is ProviderResult.Success -> {
                val number = season.sourceSeasonNumber ?: season.number
                ProviderResult.Success(result.value.seasons.firstOrNull { it.number == number }?.episodes.orEmpty())
            }
            is ProviderResult.Failure -> result
            ProviderResult.Unsupported -> ProviderResult.Unsupported
        }

    /**
     * Fetches the lists in parallel, interleaves them (films and series alternate in mixed rows), then puts
     * the French titles in with one batched lookup. A list that fails is left out when another answered.
     */
    private suspend fun lists(paths: List<List<String>>, ttl: Long, titleWaitMillis: Long): ProviderResult<List<Media>> {
        val results = coroutineScope {
            paths.map { path -> async { api.get(path, ttl, CinemetaCatalog.serializer()) } }.map { it.await() }
        }
        val pages = results.mapNotNull { (it as? ProviderResult.Success)?.value?.metas }
        if (pages.isEmpty()) {
            return results.firstOrNull { it is ProviderResult.Failure } as? ProviderResult.Failure
                ?: ProviderResult.Success(emptyList())
        }
        val metas = buildList {
            val longest = pages.maxOf { it.size }
            for (index in 0 until longest) pages.forEach { page -> page.getOrNull(index)?.let(::add) }
        }
        val language = context.language().code
        val titles = titlesFor(language).frenchTitles(metas.mapNotNull(CinemetaMapper::imdbId), titleWaitMillis)
        val items = metas
            .mapNotNull { meta ->
                CinemetaMapper.toMedia(meta, CinemetaMapper.imdbId(meta)?.let(titles::get), language = language)
            }
            .distinctBy { it.id }
        return ProviderResult.Success(items)
    }

    /** French titles are only worth looking up when the app is in French. */
    private fun titlesFor(language: String): FrenchTitleSource =
        if (language == ContentLanguage.FRENCH.code) frenchTitles else NoFrenchTitles

    private fun parseRef(ref: ProviderRef): Pair<String, String>? {
        if (ref.providerId != CinemetaMapper.PROVIDER_ID) return null
        val kind = ref.locator?.takeIf { it == CinemetaMapper.MOVIE || it == CinemetaMapper.SERIES } ?: return null
        val imdbId = ref.itemId.takeIf(WikidataFrenchTitles::isImdbId) ?: return null
        return kind to imdbId
    }

    private inline fun ProviderResult<List<Media>>.mapItems(transform: (List<Media>) -> List<Media>) =
        if (this is ProviderResult.Success) ProviderResult.Success(transform(value)) else this

    companion object {
        const val DEFAULT_BASE_URL = "https://v3-cinemeta.strem.io"
        private const val PAGE_SIZE = 50
        private const val SEARCH_TTL = 30 * 60_000L
        private const val LIST_TTL = 6 * 3_600_000L
        private const val DETAILS_TTL = 24 * 3_600_000L
        /**
         * Time a list waits for French titles not cached yet. Rows must answer within the manager's grace
         * period; titles that arrive later are cached and shown next time.
         */
        private const val LIST_TITLE_WAIT_MILLIS = 2_000L
        private const val SEARCH_TITLE_WAIT_MILLIS = 2_000L
        /** The row lookup has usually cached it already: a details page never waits long for it. */
        private const val DETAILS_TITLE_WAIT_MILLIS = 1_500L
        private val FILM_TYPES = setOf(MediaType.MOVIE, MediaType.DOCUMENTARY, MediaType.CARTOON, MediaType.ANIME)
        private val SERIES_TYPES = setOf(MediaType.SERIES, MediaType.DOCUMENTARY, MediaType.CARTOON, MediaType.ANIME)
    }
}
