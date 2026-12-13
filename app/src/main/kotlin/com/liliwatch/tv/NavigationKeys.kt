package com.liliwatch.tv

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute : NavKey

@Serializable
data object SearchRoute : NavKey

@Serializable
data class DetailsRoute(val animeId: String) : NavKey

@Serializable
data class EpisodesRoute(
    val animeId: String,
    val initialSeasonId: String? = null,
) : NavKey

@Serializable
data class PlayerSelectionRoute(
    val animeId: String,
    val seasonId: String,
    val episodeId: String,
) : NavKey

@Serializable
data object SettingsRoute : NavKey

@Serializable
data object MyListRoute : NavKey

@Serializable
data object HistoryRoute : NavKey

@Serializable
data class TestPlaybackRoute(
    val url: String,
    val directMp4: Boolean,
    val animeTitle: String? = null,
    val seasonTitle: String? = null,
    val episodeNumber: Int? = null,
    val animeId: String? = null,
    val seasonId: String? = null,
    val episodeId: String? = null,
) : NavKey
