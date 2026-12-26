package com.darkflix.tv.providers.tmdb

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season

/** Which TMDB endpoint family a title belongs to. */
internal enum class TmdbKind(val path: String) {
    MOVIE("movie"),
    TV("tv");

    companion object {
        fun fromPath(value: String?): TmdbKind? = entries.firstOrNull { it.path == value }
    }
}

/** Conversion of TMDB DTOs into DarkFlix domain models. Pure functions, easy to test. */
internal object TmdbMapper {
    const val PROVIDER_ID = "tmdb"
    const val LANGUAGE_FRENCH = "fr"
    const val LANGUAGE_ENGLISH = "en"
    private const val IMAGE_BASE = "https://image.tmdb.org/t/p/"
    private const val GENRE_ANIMATION = 16
    private const val GENRE_DOCUMENTARY = 99
    private const val MAX_CAST = 15

    fun posterUrl(path: String?) = image("w342", path)
    fun backdropUrl(path: String?) = image("w1280", path)
    fun profileUrl(path: String?) = image("w185", path)
    fun stillUrl(path: String?) = image("w300", path)

    private fun image(size: String, path: String?): String? =
        path?.takeIf { it.startsWith("/") }?.let { "$IMAGE_BASE$size$it" }

    /** Animation + Japanese = anime, documentary genre = documentary, other animation = cartoon. */
    fun classify(kind: TmdbKind, genreIds: Collection<Int>, originalLanguage: String?): MediaType = when {
        GENRE_ANIMATION in genreIds && originalLanguage.equals("ja", ignoreCase = true) -> MediaType.ANIME
        GENRE_DOCUMENTARY in genreIds -> MediaType.DOCUMENTARY
        GENRE_ANIMATION in genreIds -> MediaType.CARTOON
        kind == TmdbKind.MOVIE -> MediaType.MOVIE
        else -> MediaType.SERIES
    }

    /** Kind of a list entry: explicit `media_type` (trending, search) or the endpoint it came from. */
    fun kindOf(item: TmdbTitle, fallback: TmdbKind?): TmdbKind? = TmdbKind.fromPath(item.mediaType) ?: fallback

    /**
     * [overviewLanguage] tags the overview with the language it was requested in ("fr" for the fr-FR
     * requests, "en" for the English fallback); TMDB returns an empty overview rather than a foreign one.
     */
    fun toMedia(
        item: TmdbTitle,
        kind: TmdbKind,
        includeDetails: Boolean = false,
        overviewLanguage: String = LANGUAGE_FRENCH,
    ): Media? {
        val title = (if (kind == TmdbKind.MOVIE) item.title else item.name)
            ?.takeIf { it.isNotBlank() } ?: return null
        val genreIds = item.genreIds.ifEmpty { item.genres.map { it.id } }
        val type = classify(kind, genreIds, item.originalLanguage)
        val imdb = (item.imdbId ?: item.externalIds?.imdbId)?.takeIf { it.isNotBlank() }
        val ids = ExternalIds(tmdbId = item.id.toString(), imdbId = imdb)
        val id = ids.canonicalKey(isFilm = kind == TmdbKind.MOVIE) ?: "$PROVIDER_ID:${kind.path}:${item.id}"
        val original = if (kind == TmdbKind.MOVIE) item.originalTitle else item.originalName
        val date = if (kind == TmdbKind.MOVIE) item.releaseDate else item.firstAirDate
        return Media(
            id = id,
            title = title,
            type = type,
            alternativeTitles = listOfNotNull(original?.takeIf { it.isNotBlank() && it != title }),
            synopsis = item.overview?.trim().orEmpty(),
            synopsisLanguage = overviewLanguage.takeIf { !item.overview.isNullOrBlank() },
            genres = item.genres.map { it.name }.filter { it.isNotBlank() },
            releaseYear = date?.take(4)?.toIntOrNull(),
            posterUrl = posterUrl(item.posterPath),
            backdropUrl = backdropUrl(item.backdropPath),
            rating = item.voteAverage?.takeIf { it > 0.0 && (item.voteCount ?: 1) > 0 },
            runtimeMinutes = (if (kind == TmdbKind.MOVIE) item.runtime else item.episodeRunTime.firstOrNull())
                ?.takeIf { it > 0 },
            cast = if (includeDetails) cast(item) else emptyList(),
            seasons = if (includeDetails && kind == TmdbKind.TV) seasons(item, id) else emptyList(),
            externalIds = ids,
            sources = listOf(ProviderRef(PROVIDER_ID, "${kind.path}:${item.id}")),
            isFilm = kind == TmdbKind.MOVIE,
        )
    }

    private fun cast(item: TmdbTitle): List<CastMember> =
        item.credits?.cast.orEmpty()
            .filter { it.name.isNotBlank() }
            .take(MAX_CAST)
            .map { CastMember(it.name, it.character?.takeIf(String::isNotBlank), profileUrl(it.profilePath)) }

    /** Season 0 ("specials") is dropped unless it is the only season. */
    private fun seasons(item: TmdbTitle, mediaId: String): List<Season> {
        val kept = item.seasons.filter { it.seasonNumber > 0 }.ifEmpty { item.seasons }
        return kept.sortedBy { it.seasonNumber }.map {
            Season(
                id = "$mediaId:s${it.seasonNumber}",
                number = it.seasonNumber,
                title = it.name?.takeIf(String::isNotBlank) ?: AppStrings.get(Texts.season_number, it.seasonNumber),
                episodes = emptyList(),
                providerId = PROVIDER_ID,
                sourceSeasonNumber = it.seasonNumber,
                episodeCount = it.episodeCount,
                posterUrl = posterUrl(it.posterPath),
            )
        }
    }

    fun toEpisode(episode: TmdbEpisode, season: Season): Episode = Episode(
        id = "${season.id}:e${episode.episodeNumber}",
        number = episode.episodeNumber,
        title = episode.name?.takeIf(String::isNotBlank) ?: AppStrings.get(Texts.episode_number, episode.episodeNumber),
        durationMinutes = episode.runtime?.takeIf { it > 0 },
        summary = episode.overview.orEmpty(),
        posterUrl = stillUrl(episode.stillPath),
        seasonNumber = season.number,
    )

    /** Alternates items of two lists: a1, b1, a2, b2... without duplicates by id. */
    fun <T> interleave(first: List<T>, second: List<T>): List<T> = buildList {
        val max = maxOf(first.size, second.size)
        for (i in 0 until max) {
            first.getOrNull(i)?.let(::add)
            second.getOrNull(i)?.let(::add)
        }
    }
}
