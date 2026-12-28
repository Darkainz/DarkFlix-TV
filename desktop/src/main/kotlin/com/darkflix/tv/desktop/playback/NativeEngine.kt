package com.darkflix.tv.desktop.playback

import com.darkflix.tv.playback.PlaybackErrors

/** The native video player as [DesktopPlayerViewModel] drives it, so its rules can be tested without one. */
interface NativeEngine {
    interface Listener {
        fun onState(buffering: Boolean, idle: Boolean, ended: Boolean, ready: Boolean, durationMs: Long)
        fun onPlaying(isPlaying: Boolean, pausedByViewer: Boolean)
        fun onError(errorCode: Int)
    }

    var listener: Listener?

    /** Null once released; the start position while the stream is still opening. */
    val positionMs: Long?

    /** Null once released; 0 while unknown. */
    val durationMs: Long?
    val isPlaying: Boolean?
    val playWhenReady: Boolean?
    val ended: Boolean
    val idle: Boolean
    val videoHeight: Int?

    fun open(url: String, positionMs: Long, playNow: Boolean)
    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun setMuted(muted: Boolean)
    fun setSpeed(speed: Float)

    /** From 0 to 1; muting keeps it. */
    fun setVolume(volume: Float)
    fun release()
}

/** The kinds of failure Media Foundation tells apart, as the codes the shared rules understand. */
enum class EngineFailure(val errorCode: Int) {
    NETWORK(PlaybackErrors.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED),
    SOURCE(PlaybackErrors.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED),
    CODEC(4001),
    UNKNOWN(1000),
}
