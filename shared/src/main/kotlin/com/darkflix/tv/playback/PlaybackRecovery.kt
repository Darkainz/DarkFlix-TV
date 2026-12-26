package com.darkflix.tv.playback

/**
 * What to do when a server refuses a stream that was playing, before telling the viewer about it.
 *
 * Some video hosts (the ones behind Anime-Sama's first reader, for example) answer 404 for a few segments
 * for about a minute and then serve them again, on the same link; Media3 gives up after three quick tries.
 * Others sign their links for a limited time and answer 403 once it is over: only a new link helps there.
 */
object PlaybackRecovery {
    /** [renewLink] asks the provider for a new link first; otherwise the same one is loaded again. */
    data class Step(val delayMs: Long, val renewLink: Boolean)

    /** Playing this long after a recovery means it worked: the next refusal starts from the first step. */
    const val RECOVERED_AFTER_MS = 10_000L

    /** About a minute in all, on top of the tries Media3 makes while its buffer lasts. */
    private val WAITS_MS = listOf(1_000L, 4_000L, 10_000L, 15_000L, 15_000L, 15_000L)
    private val REFUSED_WAITS_MS = listOf(0L, 3_000L, 10_000L)

    /** A source that never showed a picture is more likely dead: it gets fewer tries. */
    private const val MAX_STEPS_BEFORE_START = 3

    /** The host may have moved the file: worth one new link among the waits. */
    private const val RENEWING_STEP = 2

    /** Whether [errorCode] is a server answering with an error, as opposed to a network or decoding problem. */
    fun handles(errorCode: Int): Boolean =
        errorCode == PlaybackErrors.ERROR_CODE_IO_BAD_HTTP_STATUS ||
            errorCode == PlaybackErrors.ERROR_CODE_IO_FILE_NOT_FOUND

    /**
     * The step to take after [attempts] recoveries in a row that did not hold, or null to give up.
     * [httpStatus] is null when unknown.
     */
    fun next(attempts: Int, httpStatus: Int?, started: Boolean): Step? {
        val refused = httpStatus == 401 || httpStatus == 403 || httpStatus == 410
        val waits = if (refused) REFUSED_WAITS_MS else WAITS_MS
        if (!started && attempts >= MAX_STEPS_BEFORE_START) return null
        val wait = waits.getOrNull(attempts) ?: return null
        return Step(delayMs = wait, renewLink = refused || attempts == RENEWING_STEP)
    }
}
