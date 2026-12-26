package com.darkflix.tv.domain.model

import kotlinx.serialization.Serializable

/**
 * Episodes [firstEpisode] to [lastEpisode] (open when null) of a season are, on TMDB, in season [tmdbSeason]
 * with [episodeOffset] added to their number. An anime catalogue numbers a long show as one run of episodes
 * that TMDB splits into seasons, or lists each TMDB season as its own title.
 */
@Serializable
data class TmdbEpisodeRange(
    val firstEpisode: Int,
    val lastEpisode: Int?,
    val tmdbSeason: Int,
    val episodeOffset: Int = 0,
) {
    fun covers(episode: Int): Boolean = episode >= firstEpisode && (lastEpisode == null || episode <= lastEpisode)
}

private fun Season.tmdbRange(episode: Int?): TmdbEpisodeRange? =
    episode?.let { number -> tmdbEpisodeRanges.firstOrNull { it.covers(number) } }

/**
 * TMDB season of [episode] of this season, for sources addressed by TMDB id. A season with
 * [Season.tmdbEpisodeRanges] gives null for an episode none covers; one without keeps its own number.
 */
fun Season?.tmdbSeasonOf(episode: Int?): Int? = when {
    this == null -> null
    tmdbEpisodeRanges.isEmpty() -> sourceSeasonNumber ?: number
    else -> tmdbRange(episode)?.tmdbSeason
}

/** [episode]'s number in its TMDB season ([tmdbSeasonOf]); null when ranges are known and none covers it. */
fun Season?.tmdbEpisodeOf(episode: Int?): Int? = when {
    episode == null -> null
    this == null || tmdbEpisodeRanges.isEmpty() -> episode
    else -> tmdbRange(episode)?.let { episode + it.episodeOffset }
}
