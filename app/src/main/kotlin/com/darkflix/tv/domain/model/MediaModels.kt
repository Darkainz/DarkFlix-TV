package com.darkflix.tv.domain.model

import kotlinx.serialization.Serializable

/**
 * A title in the DarkFlix domain: a movie, a series, an anime, a documentary or a cartoon.
 *
 * A [Media] may be the merge of several provider results (see [com.darkflix.tv.provider.MediaMerger]);
 * [sources] lists every provider that knows it. Unknown facts stay null or empty: never invent them.
 */
@Serializable
data class Media(
    /** Stable DarkFlix id: an external-id key (`imdb:…`, `tmdb:…`, `kitsu:…`) or `providerId:itemId`. */
    val id: String,
    val title: String,
    val type: MediaType,
    val alternativeTitles: List<String> = emptyList(),
    val synopsis: String = "",
    /** Primary language tag of [synopsis] ("fr", "en") when its source knows it; null when unknown. */
    val synopsisLanguage: String? = null,
    val genres: List<String> = emptyList(),
    val releaseYear: Int? = null,
    val posterUrl: String? = null,
    val backdropUrl: String? = null,
    /** Average rating out of 10, when a source provides one. */
    val rating: Double? = null,
    val runtimeMinutes: Int? = null,
    val cast: List<CastMember> = emptyList(),
    /** Empty for movies and for series whose seasons are not loaded yet. */
    val seasons: List<Season> = emptyList(),
    val externalIds: ExternalIds = ExternalIds(),
    val sources: List<ProviderRef> = emptyList(),
    /** True when the title is a single feature (a movie, or an anime film). */
    val isFilm: Boolean = type == MediaType.MOVIE,
    // Anime-Sama specific facts, kept so the legacy anime flow keeps working. Other providers leave them empty.
    val availableLanguages: List<String> = emptyList(),
    val languageSeasonUrls: Map<String, String> = emptyMap(),
    val catalogPosterUrl: String? = null,
) {
    val kitsuId: String? get() = externalIds.kitsuId

    fun refFor(providerId: String): ProviderRef? = sources.firstOrNull { it.providerId == providerId }
}

/** A season belonging to a [Media]. Episodes are loaded on demand by the provider in [providerId]. */
@Serializable
data class Season(
    val id: String,
    val number: Int,
    val title: String,
    val episodes: List<Episode>,
    /** Provider that owns this season and can load its episodes. */
    val providerId: String? = null,
    val sourceUrl: String? = null,
    val language: String = "VOSTFR",
    /** "Série", "Film" or "OAV" for Anime-Sama seasons; "Série" otherwise. */
    val contentType: String = "Série",
    val kitsuId: String? = null,
    val sourceSeasonNumber: Int? = null,
    val episodeCount: Int? = null,
    val posterUrl: String? = null,
    /**
     * TMDB season this season corresponds to, when it differs from the source's own numbering (an anime
     * catalogue lists each TMDB season as a separate title). Only routes addressed by TMDB id read it.
     */
    val tmdbSeasonNumber: Int? = null,
    /** Added to an episode number of this season to get its number in [tmdbSeasonNumber]. */
    val tmdbEpisodeOffset: Int = 0,
)

/** A playable episode inside a [Season]. */
@Serializable
data class Episode(
    val id: String,
    val number: Int,
    val title: String,
    val durationMinutes: Int? = null,
    val summary: String = "",
    val sourceReference: String? = null,
    val posterUrl: String? = null,
    val fallbackPosterUrls: List<String> = emptyList(),
    val seasonNumber: Int? = null,
)

/** Horizontal shelf displayed on the TV home screen. */
data class CatalogRow(
    val id: String,
    val title: String,
    val items: List<Media>,
)

/** Availability state reported for a player option. */
enum class PlayerAvailability {
    AVAILABLE,
    UNAVAILABLE,
}

/** How a player option is rendered: natively by Media3 or inside a WebView. */
enum class PlayerMode {
    NATIVE_MEDIA3,
    EMBEDDED_WEB,
}

/** Maps an Anime-Sama season language to the version option shown in the UI. */
fun catalogVersionOption(language: String): String? = when (language.trim().uppercase()) {
    "VOSTFR" -> "VOSTFR"
    "VF", "VF1", "VF2" -> "VF"
    "VA", "VJ", "VAR", "VKR", "VCN", "VQC" -> language.trim().uppercase()
    else -> null
}

/** A player choice for a specific episode (Anime-Sama readers). */
data class PlayerOption(
    val id: String,
    val label: String,
    val availability: PlayerAvailability,
    val mode: PlayerMode,
    val statusNote: String,
    val sourceName: String? = null,
    val referenceId: String? = null,
    val language: String = "VOSTFR",
)
