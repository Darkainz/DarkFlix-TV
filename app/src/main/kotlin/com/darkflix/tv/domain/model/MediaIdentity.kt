package com.darkflix.tv.domain.model

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.annotation.StringRes
import kotlinx.serialization.Serializable

/** Kind of title. [label] is the French UI label. */
@Serializable
enum class MediaType(@param:StringRes private val labelRes: Int) {
    MOVIE(R.string.media_type_movie),
    SERIES(R.string.media_type_series),
    ANIME(R.string.media_type_anime),
    DOCUMENTARY(R.string.media_type_documentary),
    CARTOON(R.string.media_type_cartoon),
    ;

    val label: String get() = AppStrings.get(labelRes)
}

/** Where a title can be found: the provider that returned it and that provider's own identifier. */
@Serializable
data class ProviderRef(
    val providerId: String,
    val itemId: String,
    /** Provider-specific locator (detail page URL, API path...). Opaque outside the provider. */
    val locator: String? = null,
)

/** Identifiers shared across catalogues; the main key used to merge identical results. */
@Serializable
data class ExternalIds(
    val tmdbId: String? = null,
    val imdbId: String? = null,
    val kitsuId: String? = null,
) {
    fun sharesAnyWith(other: ExternalIds): Boolean =
        (tmdbId != null && tmdbId == other.tmdbId) ||
            (imdbId != null && imdbId == other.imdbId) ||
            (kitsuId != null && kitsuId == other.kitsuId)

    /** True when both sides know an id of the same catalogue and the ids differ. */
    fun conflictsWith(other: ExternalIds): Boolean =
        (tmdbId != null && other.tmdbId != null && tmdbId != other.tmdbId) ||
            (imdbId != null && other.imdbId != null && imdbId != other.imdbId) ||
            (kitsuId != null && other.kitsuId != null && kitsuId != other.kitsuId)

    fun fillFrom(other: ExternalIds): ExternalIds = ExternalIds(
        tmdbId = tmdbId ?: other.tmdbId,
        imdbId = imdbId ?: other.imdbId,
        kitsuId = kitsuId ?: other.kitsuId,
    )

    /**
     * Stable DarkFlix id derived from external ids, or null when none is known. TMDB comes first because
     * list endpoints (search, home rows) already return it, so a title keeps the same id everywhere.
     */
    fun canonicalKey(isFilm: Boolean): String? = when {
        // TMDB keeps movies and TV shows in separate id spaces: a documentary film is still a movie.
        tmdbId != null -> "tmdb:${if (isFilm) "movie" else "tv"}:$tmdbId"
        imdbId != null -> "imdb:$imdbId"
        kitsuId != null -> "kitsu:$kitsuId"
        else -> null
    }
}

@Serializable
data class CastMember(
    val name: String,
    val role: String? = null,
    val photoUrl: String? = null,
)
