package com.darkflix.tv

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// Routes carry ids only. Titles are looked up in LibraryRepository (memory, then Room snapshot), so a
// restored back stack still works after process death. Stream URLs are never stored here: they expire.

@Serializable
data object HomeRoute : NavKey

@Serializable
data object SearchRoute : NavKey

/** "Voir tout" for one home section. [section] is a [com.darkflix.tv.provider.CatalogSection] name. */
@Serializable
data class BrowseRoute(val section: String, val title: String) : NavKey

@Serializable
data class DetailsRoute(val mediaId: String) : NavKey

@Serializable
data class EpisodesRoute(
    val mediaId: String,
    val initialSeasonId: String? = null,
) : NavKey

/** Source picker for a movie (no season/episode) or an episode. */
@Serializable
data class SourcesRoute(
    val mediaId: String,
    val seasonId: String? = null,
    val episodeId: String? = null,
) : NavKey

/** Player for a session prepared in [com.darkflix.tv.playback.PlaybackSessionStore]. */
@Serializable
data class PlayerRoute(
    val sessionKey: String,
    val mediaId: String,
    val seasonId: String? = null,
    val episodeId: String? = null,
) : NavKey

/** [tab] is a [LibraryTab] name. */
@Serializable
data class LibraryRoute(val tab: String = LibraryTab.FAVORITES.name) : NavKey

@Serializable
data object SettingsRoute : NavKey

enum class LibraryTab(val label: String) {
    FAVORITES("Favoris"),
    CONTINUE("Continuer"),
    HISTORY("Historique"),
    RECENT("Vus récemment"),
}

// ----- Legacy LiliWatch routes, still used by the old navigation until the UI migration replaces them.

@Serializable
data class PlayerSelectionRoute(
    val animeId: String,
    val seasonId: String,
    val episodeId: String,
) : NavKey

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
