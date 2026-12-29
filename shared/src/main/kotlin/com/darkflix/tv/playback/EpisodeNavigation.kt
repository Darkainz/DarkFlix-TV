package com.darkflix.tv.playback

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource

/** Direction of an episode change inside a season. */
enum class EpisodeDirection(val delta: Int) { PREVIOUS(-1), NEXT(+1) }

/** What to do with the stream search for the adjacent episode at a given moment. */
sealed interface ContinuationDecision {
    /** Keep collecting: the provider of the current source has not answered yet. */
    data object Wait : ContinuationDecision

    data class Pick(val source: StreamSource) : ContinuationDecision

    /** Every provider answered and none has a source. */
    data object NoneAvailable : ContinuationDecision
}

/** Pure logic of "épisode précédent / suivant" inside one season. */
object EpisodeNavigation {

    /** Episodes in playback order (by number, then by original order). */
    fun ordered(episodes: List<Episode>): List<Episode> =
        episodes.withIndex().sortedWith(compareBy({ it.value.number }, { it.index })).map { it.value }

    /** The episode before/after [current] in [episodes], matched by id then by number. */
    fun adjacent(episodes: List<Episode>, current: Episode, direction: EpisodeDirection): Episode? {
        val list = ordered(episodes)
        val index = list.indexOfFirst { it.id == current.id }.takeIf { it >= 0 }
            ?: list.indexOfFirst { it.number == current.number }.takeIf { it >= 0 }
            ?: return null
        return list.getOrNull(index + direction.delta)
    }

    /**
     * Decides which source continues playback on the adjacent episode, given the stream search
     * progress so far. Prefers the provider and the language of [current] so the user keeps the same
     * version (VF/VOSTFR) and the same server; waits for that provider before falling back.
     */
    fun decide(
        sources: List<StreamSource>,
        pendingProviders: Set<String>,
        done: Boolean,
        current: StreamSource,
    ): ContinuationDecision {
        val sameProvider = sources.filter { it.providerId == current.providerId }
        val sameProviderAndLanguage = sameProvider.filter { sameLanguage(it, current) }
        when {
            sameProviderAndLanguage.isNotEmpty() -> return ContinuationDecision.Pick(best(sameProviderAndLanguage, current))
            current.providerId in pendingProviders && !done -> return ContinuationDecision.Wait
        }
        if (!done) {
            // The current provider answered without a matching language: wait for the others.
            return if (pendingProviders.isEmpty() && sources.isNotEmpty()) {
                ContinuationDecision.Pick(fallback(sources, current))
            } else {
                ContinuationDecision.Wait
            }
        }
        return if (sources.isEmpty()) ContinuationDecision.NoneAvailable else ContinuationDecision.Pick(fallback(sources, current))
    }

    /**
     * [sources] in the order to try them after a choice of the viewer: the language of [current], then, on a
     * French version, those with French; then as in [decide], kind of playback, name, quality and order.
     */
    fun preferred(sources: List<StreamSource>, current: StreamSource): List<StreamSource> {
        val french = isFrench(current)
        val language = compareBy<StreamSource> {
            when {
                sameLanguage(it, current) -> 0
                french && it.language.equals("VO", ignoreCase = true) -> 2
                else -> 1
            }
        }
        // The sort keeps the order of arrival between equals.
        return sources.sortedWith(language.then(closest(current)))
    }

    private fun isFrench(source: StreamSource) = source.language?.trim()?.uppercase() in setOf("VF", "VOSTFR")

    private fun fallback(found: List<StreamSource>, current: StreamSource): StreamSource {
        // A viewer on a French version is not moved to an original one without French while there is a choice.
        val french = isFrench(current)
        val sources = if (french) {
            found.filterNot { it.language.equals("VO", ignoreCase = true) }.ifEmpty { found }
        } else {
            found
        }
        val sameLanguage = sources.filter { sameLanguage(it, current) }
        val sameProvider = sources.filter { it.providerId == current.providerId }
        return best(sameLanguage.ifEmpty { sameProvider }.ifEmpty { sources }, current)
    }

    /** Same playback kind family first (native vs web embed), then the closest quality, then order. */
    private fun best(candidates: List<StreamSource>, current: StreamSource): StreamSource =
        candidates.minWith(closest(current))

    private fun closest(current: StreamSource): Comparator<StreamSource> {
        val currentHeight = SourceRanking.qualityHeight(current.qualityLabel)
        val currentIsEmbed = current.kind == StreamKind.WEB_EMBED
        return compareBy<StreamSource> { if ((it.kind == StreamKind.WEB_EMBED) == currentIsEmbed) 0 else 1 }
            .thenBy { if (it.label == current.label) 0 else 1 }
            .thenBy { kotlin.math.abs(SourceRanking.qualityHeight(it.qualityLabel) - currentHeight) }
    }

    private fun sameLanguage(a: StreamSource, b: StreamSource): Boolean {
        val left = a.language?.trim().orEmpty()
        val right = b.language?.trim().orEmpty()
        return left.equals(right, ignoreCase = true)
    }
}
