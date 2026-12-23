package com.darkflix.tv.domain.model

/**
 * Season number as TMDB counts it, for sources addressed by TMDB id. An anime catalogue lists each TMDB
 * season as its own title, so its season knows the TMDB season it is ([Season.tmdbSeasonNumber]).
 */
fun Season?.tmdbSeason(): Int? = this?.let { tmdbSeasonNumber ?: sourceSeasonNumber ?: number }

/** Episode [number] of this season, as TMDB counts it in [tmdbSeason]. */
fun Season?.tmdbEpisode(number: Int?): Int? = number?.plus(this?.tmdbEpisodeOffset ?: 0)
