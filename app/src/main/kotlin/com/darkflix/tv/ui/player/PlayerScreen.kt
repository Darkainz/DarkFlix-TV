package com.darkflix.tv.ui.player

import androidx.compose.runtime.Composable

/**
 * Full-screen player for the session [sessionKey] of [com.darkflix.tv.playback.PlaybackSessionStore].
 * Handles resume, progress saving, tracks, next episode. [onChooseSource] sends the user back to the
 * source picker (unknown session after process death, or every source failed).
 *
 * CONTRACT: this signature is wired by the navigation. Keep it.
 */
@Composable
fun PlayerScreen(
    sessionKey: String,
    onBack: () -> Unit,
    onChooseSource: () -> Unit,
) {
    // Implemented by the player migration.
}
