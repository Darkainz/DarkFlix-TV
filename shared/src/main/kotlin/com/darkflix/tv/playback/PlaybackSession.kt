package com.darkflix.tv.playback

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.StreamSource
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Everything the player needs to start: the title, the episode, the chosen source and where to start. */
data class PlaybackRequest(
    val media: Media,
    val season: Season?,
    val episode: Episode?,
    val source: StreamSource,
    /** Other sources found for the same title, used to fall back when [source] fails. */
    val alternatives: List<StreamSource> = emptyList(),
    val startPositionMs: Long = 0L,
    /**
     * Started by "Lecture auto": [alternatives] are in ranking order and the player moves on to the next one
     * by itself when this source fails or does not start.
     */
    val auto: Boolean = false,
    /** The source is from another provider than before: the player says so once, when it opens it. */
    val announceProvider: Boolean = false,
)

/**
 * Hands a [PlaybackRequest] from the source picker to the player without putting stream URLs in the
 * saved back stack. Sessions live for the process; after process death the player finds no session
 * and sends the user back to the source picker.
 */
class PlaybackSessionStore {
    private val sessions = ConcurrentHashMap<String, PlaybackRequest>()

    fun put(request: PlaybackRequest): String {
        val key = UUID.randomUUID().toString()
        sessions[key] = request
        if (sessions.size > MAX_SESSIONS) sessions.keys.firstOrNull()?.let(sessions::remove)
        return key
    }

    fun get(key: String): PlaybackRequest? = sessions[key]

    fun replace(key: String, request: PlaybackRequest) {
        sessions[key] = request
    }

    private companion object {
        const val MAX_SESSIONS = 20
    }
}
