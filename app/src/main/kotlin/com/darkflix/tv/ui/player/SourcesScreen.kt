package com.darkflix.tv.ui.player

import androidx.compose.runtime.Composable

/**
 * Source picker for a movie (seasonId/episodeId null) or an episode: lists the streams found by every
 * enabled provider, then prepares a [com.darkflix.tv.playback.PlaybackRequest] and calls [onPlay] with
 * the key returned by [com.darkflix.tv.playback.PlaybackSessionStore.put].
 *
 * CONTRACT: this signature is wired by the navigation. Keep it.
 */
@Composable
fun SourcesScreen(
    mediaId: String,
    seasonId: String?,
    episodeId: String?,
    onBack: () -> Unit,
    onPlay: (sessionKey: String) -> Unit,
) {
    // Implemented by the player migration.
}
