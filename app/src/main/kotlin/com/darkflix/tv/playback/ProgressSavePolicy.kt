package com.darkflix.tv.playback

/**
 * Decides when the player writes the playback position to the library.
 *
 * - Periodically while playing, every [intervalMs] of wall-clock time.
 * - Immediately on pause, on source/episode change and when the player closes ([forced] saves).
 * - Never while the duration is unknown (nothing meaningful to resume) and never twice for the same
 *   position, so a paused player does not rewrite the same row.
 *
 * Not thread-safe: the player calls it from the main thread only.
 */
class ProgressSavePolicy(private val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    private var lastSaveAtMs: Long? = null
    private var lastSavedPositionMs: Long? = null

    /** Whether a periodic tick at [nowMs] should save [positionMs]. */
    fun shouldSaveOnTick(nowMs: Long, isPlaying: Boolean, positionMs: Long, durationMs: Long): Boolean {
        if (!isPlaying || !isSaveable(positionMs, durationMs)) return false
        val last = lastSaveAtMs
        if (last == null) {
            // First tick: start the interval now, a save at 0 s would only erase a previous position.
            lastSaveAtMs = nowMs
            return false
        }
        return nowMs - last >= intervalMs && positionMs != lastSavedPositionMs
    }

    /** Whether a forced save (pause, leave, switch) of [positionMs] is worth writing. */
    fun shouldSaveForced(positionMs: Long, durationMs: Long): Boolean =
        isSaveable(positionMs, durationMs) && positionMs != lastSavedPositionMs

    /** Records that [positionMs] was written at [nowMs]. */
    fun markSaved(nowMs: Long, positionMs: Long) {
        lastSaveAtMs = nowMs
        lastSavedPositionMs = positionMs
    }

    /** Starts over for a new episode or source. */
    fun reset() {
        lastSaveAtMs = null
        lastSavedPositionMs = null
    }

    companion object {
        const val DEFAULT_INTERVAL_MS = 10_000L

        fun isSaveable(positionMs: Long, durationMs: Long): Boolean =
            PlaybackFormatting.isKnownDuration(durationMs) && positionMs >= 0L
    }
}
