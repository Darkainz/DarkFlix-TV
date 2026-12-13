package com.darkflix.tv.domain.model

import androidx.compose.ui.graphics.Color

/**
 * Represents an anime entry in the DarkFlix TV domain layer.
 */
data class Anime(
    val id: String,
    val title: String,
    val alternativeTitles: List<String>,
    val synopsis: String,
    val genres: List<String>,
    val releaseYear: Int,
    val accentColor: Color,
    val secondaryColor: Color = accentColor.copy(alpha = 0.65f),
    val badgeLabel: String = "Catalogue",
    val seasons: List<Season>,
    val posterUrl: String? = null,
    val availableLanguages: List<String> = emptyList(),
    val languageSeasonUrls: Map<String, String> = emptyMap(),
    val isFilm: Boolean = false,
    val kitsuId: String? = null,
    val catalogPosterUrl: String? = null,
)

/**
 * Represents a season belonging to an [Anime].
 */
data class Season(
    val id: String,
    val number: Int,
    val title: String,
    val episodes: List<Episode>,
    val sourceUrl: String? = null,
    val language: String = "VOSTFR",
    val contentType: String = "Série",
    val kitsuId: String? = null,
    val sourceSeasonNumber: Int? = null,
)

/**
 * Represents a playable episode inside a [Season].
 */
data class Episode(
    val id: String,
    val number: Int,
    val title: String,
    val durationMinutes: Int? = null,
    val summary: String = "",
    val sourceReference: String? = null,
    val posterUrl: String? = null,
    val fallbackPosterUrls: List<String> = emptyList(),
)

/**
 * Horizontal shelf displayed on the TV home screen.
 */
data class CatalogRow(
    val id: String,
    val title: String,
    val items: List<Anime>,
)

/**
 * Availability state reported for a player option.
 */
enum class PlayerAvailability {
    AVAILABLE,
    UNAVAILABLE,
}

/**
 * Planned playback integration mode (simulated during prototype phase).
 */
enum class PlayerMode {
    SIMULATED,
    NATIVE_MEDIA3,
    EMBEDDED_WEB,
}

enum class PlaybackLanguage(val label: String) {
    VOSTFR("VOSTFR"),
    VF("VF"),
    VF2("VF2"),
    VA("VA"),
    VJ("VJ"),
    VAR("VAR"),
    VKR("VKR"),
    VCN("VCN"),
    VQC("VQC"),
}

fun catalogVersionOption(language: String): String? = when {
    language.equals("VOSTFR", ignoreCase = true) -> "VOSTFR"
    language.startsWith("VF", ignoreCase = true) -> "VF"
    else -> null
}

/**
 * Represents a player choice for a specific episode.
 */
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
