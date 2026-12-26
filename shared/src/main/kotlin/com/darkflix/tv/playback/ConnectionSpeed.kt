package com.darkflix.tv.playback

/**
 * Remembers the speed videos were last downloaded at, in bits per second.
 *
 * Automatic quality starts from a guess of the connection. Media3's own is low: every video opened in 480p,
 * even on a line that carries far more than 1080p.
 */
class ConnectionSpeed(private val load: () -> Long, private val save: (Long) -> Unit) {
    private var measuredBytes = 0L

    /** The guess to start from; null when nothing reliable is known yet, which leaves Media3's own. */
    fun initial(): Long? = load().takeIf { it > 0 }?.let { (it * CAUTION_PERCENT / 100).coerceIn(MIN_BPS, MAX_BPS) }

    /** A download of [bytes] was measured, after which the player estimates [estimateBps]. */
    @Synchronized
    fun onMeasured(bytes: Long, estimateBps: Long) {
        measuredBytes += bytes
        // The first small files say little: they are over before the connection reaches its speed.
        if (measuredBytes >= RELIABLE_BYTES && estimateBps > 0) save(estimateBps)
    }

    companion object {
        const val RELIABLE_BYTES = 10_000_000L
        const val MIN_BPS = 1_000_000L

        /**
         * The line may be slower than last time, and a video that starts in too high a quality stays in it:
         * with nothing in reserve, Media3 cannot switch down. Better a start in 480p than one that stalls.
         */
        const val CAUTION_PERCENT = 70

        /** Enough for 4K; a file served from a cache can measure far more than the line carries. */
        const val MAX_BPS = 40_000_000L

        /**
         * Part of the measured speed a quality may take. The small files of a low quality measure less than
         * the line carries: with Media3's own 0.7 on top, a line good enough for 1080p stayed in 480p.
         */
        const val BANDWIDTH_FRACTION = 0.9f
    }
}
