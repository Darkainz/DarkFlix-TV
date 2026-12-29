package com.darkflix.tv.playback

/**
 * Takes an embedded page's video to a saved position, once, and tells which of the positions the page reports
 * are worth keeping. A seek takes a moment to land: the reports in between still show where the page started,
 * and keeping them would overwrite the saved position with the very start of the title.
 */
class EmbedResume(
    startMs: Long,
    private val toleranceMs: Long = TOLERANCE_MS,
    private val settleMs: Long = SETTLE_MS,
) {
    /** Where to take the video; 0 once dealt with. */
    private var pendingMs = startMs.coerceAtLeast(0L)
    private var seekingToMs = 0L
    private var seekSentAtMs = 0L

    /**
     * A frame's video was chosen: returns how far to seek it, or null. Only forward, since the page may
     * resume by itself. Settled by the first video that can hold the position (an advert cannot); a
     * full-length video too short for it, or that would only show its end, starts where it is.
     */
    fun seekFor(report: EmbedPlayback, nowMs: Long, fullLengthMs: Long): Long? {
        val target = pendingMs
        if (target == 0L) return null
        if (target >= report.durationMs && report.durationMs < fullLengthMs) return null
        pendingMs = 0L
        if (target > report.durationMs - END_MARGIN_MS || target - report.positionMs <= toleranceMs) return null
        seekingToMs = target
        seekSentAtMs = nowMs
        return target - report.positionMs
    }

    /** The position to keep from [report], or null while the video is not yet where it should be. */
    fun keep(report: EmbedPlayback, nowMs: Long): Long? {
        if (pendingMs != 0L) return null
        if (seekingToMs != 0L) {
            val landed = report.positionMs >= seekingToMs - toleranceMs
            if (!landed && nowMs - seekSentAtMs <= settleMs) return null
            seekingToMs = 0L
        }
        return report.positionMs
    }

    private companion object {
        const val TOLERANCE_MS = 5_000L

        /** As in [ResumeCheck]: resuming this close to the end would only show the end. */
        const val END_MARGIN_MS = 10_000L

        /** A page that ignores the seek is followed from then on. */
        const val SETTLE_MS = 10_000L
    }
}
