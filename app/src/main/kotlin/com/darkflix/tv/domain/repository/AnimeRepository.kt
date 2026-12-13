package com.darkflix.tv.domain.repository

import com.darkflix.tv.domain.model.Anime
import com.darkflix.tv.domain.model.CatalogRow
import com.darkflix.tv.domain.model.PlayerOption

/**
 * Domain contract isolating UI screens from catalog, metadata, and local storage sources.
 */
interface AnimeRepository {
    fun getHomeRows(): List<CatalogRow>
    fun searchAnime(query: String): List<Anime>
    fun getAnimeById(animeId: String): Anime?
    fun getPlayerOptions(animeId: String, seasonId: String, episodeId: String): List<PlayerOption>
}
