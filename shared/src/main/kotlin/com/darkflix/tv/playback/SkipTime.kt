package com.darkflix.tv.playback

import kotlinx.serialization.Serializable

/** What an [SkipTime] interval skips: the opening or the ending. */
@Serializable
enum class SkipKind { INTRO, OUTRO }

/**
 * One intro/outro interval (AniSkip), kept with an offline anime episode so the player can offer to
 * skip it without any network.
 */
@Serializable
data class SkipTime(
    val startMs: Long,
    val endMs: Long,
    val kind: SkipKind = SkipKind.INTRO,
) {
    val isValid: Boolean get() = startMs >= 0L && endMs > startMs

    /** True while [positionMs] is inside the interval. */
    fun contains(positionMs: Long): Boolean = positionMs in startMs until endMs
}

/** The skip interval covering [positionMs], if any. */
fun List<SkipTime>.activeAt(positionMs: Long): SkipTime? = firstOrNull { it.isValid && it.contains(positionMs) }
