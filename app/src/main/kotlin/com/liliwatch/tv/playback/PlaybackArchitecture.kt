package com.liliwatch.tv.playback

import com.liliwatch.tv.domain.model.PlayerOption

/**
 * Isolated playback layer contracts (Section 3 & 4 of LiliWatch Cahier des charges v3.0).
 * Real Media3 / WebView implementations are deferred until V3 authorization & validation.
 */
interface PlayerProvider {
    fun listAuthorizedPlayers(animeId: String, seasonId: String, episodeId: String): List<PlayerOption>
}

sealed interface PlaybackSessionState {
    data object Idle : PlaybackSessionState
    data class SimulatedReady(val option: PlayerOption) : PlaybackSessionState
    data class Error(val message: String) : PlaybackSessionState
}

class PlaybackSessionManager {
    fun prepareSimulatedSession(option: PlayerOption): PlaybackSessionState {
        return when (option.availability) {
            com.liliwatch.tv.domain.model.PlayerAvailability.AVAILABLE ->
                PlaybackSessionState.SimulatedReady(option)
            com.liliwatch.tv.domain.model.PlayerAvailability.UNAVAILABLE ->
                PlaybackSessionState.Error("Ce lecteur est indisponible. Essayez-en un autre.")
        }
    }
}

interface PopupPolicy {
    fun shouldAllowSecondaryWindow(originHint: String?): Boolean
}

interface NativePlayerEngine
interface EmbeddedWebPlayer
interface PlaybackFallbackManager
