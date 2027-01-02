package com.darkflix.tv.playback

import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource

/** What the viewer asks of an automatic pick, and what this device can play. */
data class PickPreference(
    val language: String?,
    /** Highest quality wanted, or null for no limit. */
    val maxHeight: Int?,
    val supports: (StreamSource) -> Boolean = { true },
)

/** Why the first source of [SourcePick.order] comes before the second one, to say it to the viewer. */
enum class PickReason { ONLY, LANGUAGE, QUALITY, RELIABILITY, PLAYER, DEFAULT }

/**
 * The automatic pick among the sources of a provider. The criteria are applied in turn and the first one
 * that separates two sources decides: no score is added up, and what is not known stays unknown. The order
 * never depends on the order the sources arrived in.
 */
object SourcePick {

    /** [sources] that can be played here with nothing asked of the viewer, best first. */
    fun order(
        sources: List<StreamSource>,
        preference: PickPreference,
        memory: (StreamSource) -> Int,
        playedHeight: (StreamSource) -> Int,
    ): List<StreamSource> {
        val comparator = criteria(preference, memory, playedHeight)
            .map { it.second }
            .reduce { first, then -> first.then(then) }
        return sources.filter { it.isReadyToPlay && preference.supports(it) }.sortedWith(comparator)
    }

    /** The first criterion separating the first source of [ordered] from the second. */
    fun reason(
        ordered: List<StreamSource>,
        preference: PickPreference,
        memory: (StreamSource) -> Int,
        playedHeight: (StreamSource) -> Int,
    ): PickReason {
        if (ordered.size < 2) return PickReason.ONLY
        return criteria(preference, memory, playedHeight)
            .firstOrNull { (_, comparator) -> comparator.compare(ordered[0], ordered[1]) != 0 }
            ?.first ?: PickReason.DEFAULT
    }

    private fun criteria(
        preference: PickPreference,
        memory: (StreamSource) -> Int,
        playedHeight: (StreamSource) -> Int,
    ): List<Pair<PickReason, Comparator<StreamSource>>> {
        fun height(source: StreamSource) =
            playedHeight(source).takeIf { it > 0 } ?: SourceRanking.qualityHeight(source.qualityLabel)

        // Within the maximum, then unknown, then above it.
        fun qualityClass(height: Int) = when {
            height <= 0 -> 1
            preference.maxHeight != null && height > preference.maxHeight -> 2
            else -> 0
        }

        return listOf(
            PickReason.RELIABILITY to compareBy<StreamSource> { if (memory(it) < 0) 1 else 0 },
            PickReason.LANGUAGE to compareBy<StreamSource> { languageClass(it, preference.language) },
            // The highest picture within the maximum; above it, the closest one.
            PickReason.QUALITY to compareBy<StreamSource> { qualityClass(height(it)) }
                .thenBy { source -> height(source).let { if (qualityClass(it) == 0) -it else it } },
            PickReason.RELIABILITY to compareBy<StreamSource> { if (memory(it) > 0) 0 else 1 },
            PickReason.PLAYER to compareBy<StreamSource> { if (it.kind == StreamKind.WEB_EMBED) 1 else 0 },
            PickReason.DEFAULT to compareBy<StreamSource>({ it.label }, { it.id }, { it.providerId }),
        )
    }

    /** The requested language, then an unknown one, then another one, then a French viewer's "VO". */
    private fun languageClass(source: StreamSource, wanted: String?): Int = when {
        wanted.isNullOrBlank() || SourceRanking.matchesLanguage(source, wanted) -> 0
        SourceRanking.lacksFrench(source, wanted) -> 3
        source.language?.trim()?.lowercase().orEmpty() in UNKNOWN_LANGUAGES -> 1
        else -> 2
    }

    private val UNKNOWN_LANGUAGES = setOf("", "?", "und", "unknown")
}
