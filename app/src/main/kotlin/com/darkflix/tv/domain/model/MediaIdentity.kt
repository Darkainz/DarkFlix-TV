package com.darkflix.tv.domain.model

import kotlinx.serialization.Serializable

/** Kind of title. [label] is the French UI label. */
@Serializable
enum class MediaType(val label: String) {
    MOVIE("Film"),
    SERIES("Série"),
    ANIME("Anime"),
    DOCUMENTARY("Documentaire"),
    CARTOON("Dessin animé"),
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

    /** Stable DarkFlix id derived from the strongest external id, or null when none is known. */
    fun canonicalKey(type: MediaType): String? = when {
        imdbId != null -> "imdb:$imdbId"
        tmdbId != null -> "tmdb:${if (type == MediaType.MOVIE) "movie" else "tv"}:$tmdbId"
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
