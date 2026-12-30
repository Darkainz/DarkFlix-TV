package com.darkflix.tv.playback

import kotlin.math.abs
import kotlin.math.max

enum class ResumeVerdict { SAME, DIFFERENT_LENGTH, BEYOND_END }

/** Whether the position reached in one video still makes sense in the one that replaces it. */
object ResumeCheck {
    /** Resuming this close to the end would only show the end. */
    private const val END_MARGIN_MS = 10_000L

    /** Credits, a recap or an advert: less than this is the same video. */
    private const val SAME_LENGTH_MS = 90_000L
    private const val SAME_LENGTH_PERCENT = 5

    fun check(oldDurationMs: Long, newDurationMs: Long, positionMs: Long): ResumeVerdict {
        if (!PlaybackFormatting.isKnownDuration(newDurationMs)) return ResumeVerdict.SAME
        // The new length is enough to see that the position does not fit; comparing takes both.
        if (positionMs > newDurationMs - END_MARGIN_MS) return ResumeVerdict.BEYOND_END
        if (!PlaybackFormatting.isKnownDuration(oldDurationMs)) return ResumeVerdict.SAME
        val tolerance = max(SAME_LENGTH_MS, oldDurationMs * SAME_LENGTH_PERCENT / 100)
        return if (abs(oldDurationMs - newDurationMs) > tolerance) ResumeVerdict.DIFFERENT_LENGTH else ResumeVerdict.SAME
    }
}
