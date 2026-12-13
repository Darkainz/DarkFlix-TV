package com.darkflix.tv.domain.repository

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.CatalogRow
import com.darkflix.tv.domain.model.PlayerOption

/**
 * Domain contract isolating UI screens from catalog, metadata, and local storage sources.
 */
interface AnimeRepository {
    fun getHomeRows(): List<CatalogRow>
    fun searchAnime(query: String): List<Media>
    fun getAnimeById(animeId: String): Media?
    fun getPlayerOptions(animeId: String, seasonId: String, episodeId: String): List<PlayerOption>
}
