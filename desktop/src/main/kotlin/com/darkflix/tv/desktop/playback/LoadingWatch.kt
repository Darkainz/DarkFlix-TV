package com.darkflix.tv.desktop.playback

/**
 * Whether a video the library says is loading is really waiting for data. On Windows the library may keep
 * saying "loading" all through a stream that plays: once the position has moved, only a playing video that
 * stops moving counts as loading.
 */
internal class LoadingWatch {
    private var lastPositionMs = -1L
    private var stillPolls = 0
    private var stale = false

    /** Another stream is opened: the library is believed until its position moves. */
    fun reset() {
        afterSeek()
        stale = false
    }

    /**
     * A seek changes the position without anything having played: movement is counted afresh. What is known
     * of the library's "loading" still holds, or a video sought while paused would wait for ever.
     */
    fun afterSeek() {
        lastPositionMs = -1L
        stillPolls = 0
    }

    /** One look at the player; [playing] is what it means to do, moving or not. */
    fun note(positionMs: Long, loading: Boolean, playing: Boolean) {
        val moved = lastPositionMs >= 0L && positionMs != lastPositionMs
        lastPositionMs = positionMs
        // A paused video stands still without waiting for anything.
        stillPolls = if (moved || !playing) 0 else stillPolls + 1
        when {
            !loading -> stale = false
            moved -> stale = true
            stillPolls >= STILL_POLLS -> stale = false
        }
    }

    fun isWaiting(loading: Boolean) = loading && !stale

    companion object {
        /** Polls without movement, about a second and a half, before a playing video counts as stalled. */
        const val STILL_POLLS = 6
    }
}
