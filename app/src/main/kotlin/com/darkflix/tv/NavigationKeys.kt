package com.darkflix.tv

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

// Routes carry ids only. Titles are looked up in LibraryRepository (memory, then Room snapshot), so a
// restored back stack still works after process death. Stream URLs are never stored here: they expire.

@Serializable
data object HomeRoute : NavKey

/**
 * First-launch TMDB token screen. It is the root of the back stack only on the first launch (no token and
 * set-up not completed); leaving it replaces the whole stack by [HomeRoute], so Back never returns to it.
 */
@Serializable
data object SetupRoute : NavKey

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

enum class LibraryTab(@param:StringRes private val labelRes: Int) {
    FAVORITES(R.string.library_tab_favorites),
    CONTINUE(R.string.library_tab_continue),
    HISTORY(R.string.library_tab_history),
    RECENT(R.string.library_tab_recent),
    ;

    val label: String get() = AppStrings.get(labelRes)
}
