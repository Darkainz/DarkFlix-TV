package com.darkflix.tv.playback

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.darkflix.tv.provider.StreamSource
import kotlin.math.max
import kotlin.math.min

/**
 * What the app remembers about the sources it played: a source that played for a while is tried first the
 * next time, one that failed to start is tried last. The memory is per kind of source (its provider and
 * label), not per title, because a dead server is dead for every title.
 */
interface SourceMemory {
    /** Above 0: played before; below 0: failed recently; 0: unknown. */
    fun score(source: StreamSource): Int

    fun recordSuccess(source: StreamSource)

    fun recordFailure(source: StreamSource)

    /** Height in pixels of the picture this kind of source really gave last time it played, or 0. */
    fun height(source: StreamSource): Int = 0

    /** Remembers the picture [source] really gave: labels often promise "HD" for a 360p file. */
    fun recordHeight(source: StreamSource, height: Int) = Unit

    /** Remembers nothing: the default where no memory is wired. */
    object None : SourceMemory {
        override fun score(source: StreamSource): Int = 0
        override fun recordSuccess(source: StreamSource) = Unit
        override fun recordFailure(source: StreamSource) = Unit
    }

    companion object {
        /** Scores stay within this bound so a long streak never takes more than a few results to undo. */
        const val MAX_SCORE = 3

        /**
         * How long a failure counts. A server is often only down for a while, and a source ranked last is
         * not tried again on its own, so without an end one bad evening would demote it for ever.
         */
        const val FAILURE_TTL_MS = 24L * 60 * 60 * 1000

        /** The memory key of [source]: its provider and its label. */
        fun familyOf(source: StreamSource): String = "${source.providerId}|${source.label}"
    }
}

/** [SourceMemory] kept in a private [SharedPreferences] file, one "score:time[:height]" entry per source kind. */
class SharedPreferencesSourceMemory internal constructor(
    private val prefs: SharedPreferences,
    private val clock: () -> Long = System::currentTimeMillis,
) : SourceMemory {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("darkflix_source_memory", Context.MODE_PRIVATE),
    )

    override fun score(source: StreamSource): Int {
        val entry = prefs.getString(key(source), null) ?: return 0
        val score = entry.substringBefore(':').toIntOrNull() ?: return 0
        if (score >= 0) return score
        val time = entry.split(':').getOrNull(1)?.toLongOrNull() ?: return 0
        return if (clock() - time < SourceMemory.FAILURE_TTL_MS) score else 0
    }

    override fun height(source: StreamSource): Int =
        prefs.getString(key(source), null)?.split(':')?.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(0) ?: 0

    // One success clears past failures and one failure clears past successes: the latest news wins.
    override fun recordSuccess(source: StreamSource) =
        store(source, min(max(score(source), 0) + 1, SourceMemory.MAX_SCORE), height(source))

    override fun recordFailure(source: StreamSource) =
        store(source, max(min(score(source), 0) - 1, -SourceMemory.MAX_SCORE), height(source))

    override fun recordHeight(source: StreamSource, height: Int) {
        if (height > 0) store(source, score(source), height)
    }

    private fun store(source: StreamSource, score: Int, height: Int) {
        val key = key(source)
        prefs.edit {
            // A label that changes every season would otherwise grow the file for ever.
            if (prefs.all.size >= MAX_ENTRIES && !prefs.contains(key)) clear()
            putString(key, if (height > 0) "$score:${clock()}:$height" else "$score:${clock()}")
        }
    }

    private fun key(source: StreamSource) = SourceMemory.familyOf(source)

    private companion object {
        const val MAX_ENTRIES = 400
    }
}
