package com.darkflix.tv.providers.tmdb

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Paged TMDB list response (search, trending, popular, discover...). */
@Serializable
internal data class TmdbPage(
    val results: List<TmdbTitle> = emptyList(),
)

/**
 * One TMDB movie or TV title. The same shape serves list entries and detail responses, so every field
 * is optional: list endpoints only fill a subset.
 */
@Serializable
internal data class TmdbTitle(
    val id: Int,
    @SerialName("media_type") val mediaType: String? = null,
    val title: String? = null,
    val name: String? = null,
    @SerialName("original_title") val originalTitle: String? = null,
    @SerialName("original_name") val originalName: String? = null,
    @SerialName("original_language") val originalLanguage: String? = null,
    val overview: String? = null,
    @SerialName("poster_path") val posterPath: String? = null,
    @SerialName("backdrop_path") val backdropPath: String? = null,
    @SerialName("release_date") val releaseDate: String? = null,
    @SerialName("first_air_date") val firstAirDate: String? = null,
    @SerialName("genre_ids") val genreIds: List<Int> = emptyList(),
    val genres: List<TmdbGenre> = emptyList(),
    @SerialName("vote_average") val voteAverage: Double? = null,
    @SerialName("vote_count") val voteCount: Int? = null,
    val runtime: Int? = null,
    @SerialName("episode_run_time") val episodeRunTime: List<Int> = emptyList(),
    @SerialName("imdb_id") val imdbId: String? = null,
    @SerialName("external_ids") val externalIds: TmdbExternalIds? = null,
    val credits: TmdbCredits? = null,
    val seasons: List<TmdbSeason> = emptyList(),
)

@Serializable
internal data class TmdbGenre(val id: Int, val name: String = "")

@Serializable
internal data class TmdbExternalIds(@SerialName("imdb_id") val imdbId: String? = null)

@Serializable
internal data class TmdbCredits(val cast: List<TmdbCast> = emptyList())

@Serializable
internal data class TmdbCast(
    val name: String = "",
    val character: String? = null,
    @SerialName("profile_path") val profilePath: String? = null,
)

@Serializable
internal data class TmdbSeason(
    @SerialName("season_number") val seasonNumber: Int,
    val name: String? = null,
    @SerialName("episode_count") val episodeCount: Int? = null,
    @SerialName("poster_path") val posterPath: String? = null,
)

/** Response of `/tv/{id}/season/{n}`. */
@Serializable
internal data class TmdbSeasonDetails(val episodes: List<TmdbEpisode> = emptyList())

@Serializable
internal data class TmdbEpisode(
    @SerialName("episode_number") val episodeNumber: Int,
    val name: String? = null,
    val overview: String? = null,
    val runtime: Int? = null,
    @SerialName("still_path") val stillPath: String? = null,
)
