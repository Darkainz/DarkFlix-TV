package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamProgress
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withTimeoutOrNull

/** Outcome of a move to the previous or next episode. */
sealed interface ContinuationResult {
    /** Ready to play: replaces the current session. */
    data class Ready(val request: PlaybackRequest) : ContinuationResult

    /** No episode in that direction inside the season (or the title is a movie). */
    data object NoEpisode : ContinuationResult

    /** The episode exists but no source could be found or resolved. */
    data class Unavailable(val message: String) : ContinuationResult
}

/**
 * Finds and prepares the adjacent episode of the one being played, inside the same season:
 * loads the season's episodes when needed, searches its streams with [ProviderManager.streams], then
 * resolves a source with [ProviderManager.resolve], falling back to the other candidates.
 *
 * "Lecture auto" takes the source [EpisodeNavigation.decide] picks, then the others in ranking order. After
 * a choice of the viewer, every candidate of the current provider is tried first: another provider is only
 * used when none of them resolves.
 */
class EpisodeContinuation(
    private val providerManager: ProviderManager,
    /** Saved resume position of an episode (0 when none). */
    private val resumePositionMs: suspend (Media, Season, Episode) -> Long = { _, _, _ -> 0L },
    private val maxResolveAttempts: Int = DEFAULT_MAX_RESOLVE_ATTEMPTS,
    /** Orders the other sources of a "Lecture auto" session, which the player walks on its own. */
    private val rankForAuto: (List<StreamSource>) -> List<StreamSource> = { it },
    /** Whether this device can play a source: one it cannot is not a candidate of the viewer's provider. */
    private val supports: (StreamSource) -> Boolean = { true },
) {
    /** The adjacent episode itself, or null; loads the season's episodes when they are missing. */
    suspend fun adjacentEpisode(current: PlaybackRequest, direction: EpisodeDirection): Pair<Season, Episode>? {
        val season = current.season ?: return null
        val episode = current.episode ?: return null
        val episodes = episodesOf(current.media, season)
        val target = EpisodeNavigation.adjacent(episodes, episode, direction) ?: return null
        return season.copy(episodes = episodes) to target
    }

    suspend fun resolve(current: PlaybackRequest, direction: EpisodeDirection): ContinuationResult {
        val (season, target) = adjacentEpisode(current, direction) ?: return ContinuationResult.NoEpisode
        val media = current.media.copy(
            seasons = current.media.seasons.map { if (it.id == season.id) season else it },
        )
        var lastError: ProviderError? = null

        /** The first of [tries] that resolves, ready to play with the rest of [listed] as alternatives. */
        suspend fun firstReady(tries: List<StreamSource>, listed: List<StreamSource>): ContinuationResult.Ready? {
            for (candidate in tries) {
                when (val resolved = providerManager.resolve(candidate)) {
                    is ProviderResult.Success -> return ContinuationResult.Ready(
                        PlaybackRequest(
                            media = media,
                            season = season,
                            episode = target,
                            source = resolved.value,
                            alternatives = listed.filterNot { it.sameAs(candidate) },
                            startPositionMs = resumePositionMs(media, season, target),
                            auto = current.auto,
                        ),
                    )
                    is ProviderResult.Failure -> lastError = resolved.error
                    ProviderResult.Unsupported -> Unit
                }
            }
            return null
        }

        // A source the viewer must pass a check for cannot follow on by itself.
        val streams = providerManager.streams(media, season, target).map { step ->
            step.copy(sources = step.sources.filter { it.manualVerification == null })
        }
        var ready: ContinuationResult.Ready? = null
        if (current.auto) {
            searchSources(streams, current.source)?.let { (chosen, others) ->
                val candidates = listOf(chosen) + rankForAuto(others.filterNot { it.sameAs(chosen) })
                ready = firstReady(candidates.take(maxResolveAttempts), candidates)
            }
        } else {
            val providerId = current.source.providerId
            var ownTried = false

            fun candidates(sources: List<StreamSource>) = sources.filter { it.isPlayable && supports(it) }

            streams
                .transformWhile<StreamProgress, Unit> { step ->
                    val (own, others) = step.sources.partition { it.providerId == providerId }
                    val listed = EpisodeNavigation.preferred(own, current.source) +
                        EpisodeNavigation.preferred(others, current.source)
                    // The viewer's provider first, as soon as it answers: more tries than elsewhere, within a time.
                    if (!ownTried && providerId !in step.pendingProviders) {
                        ownTried = true
                        val tries = candidates(listed).filter { it.providerId == providerId }
                        ready = withTimeoutOrNull(OWN_PROVIDER_TIME_MS) {
                            firstReady(tries.take(MAX_OWN_PROVIDER_ATTEMPTS), listed)
                        }
                    }
                    // None of them: the other providers, once they have all answered.
                    if (ready == null && step.done) {
                        val tries = candidates(listed).filter { it.providerId != providerId }
                        ready = firstReady(tries.take(maxResolveAttempts), listed)
                    }
                    ready == null && !step.done
                }
                .collect { }
        }
        return ready ?: ContinuationResult.Unavailable(
            lastError?.message ?: AppStrings.get(Texts.no_source_for_episode, target.number),
        )
    }

    private suspend fun episodesOf(media: Media, season: Season): List<Episode> {
        if (season.episodes.isNotEmpty()) return season.episodes
        return (providerManager.episodes(media, season) as? ProviderResult.Success)?.value.orEmpty()
    }

    companion object {
        const val DEFAULT_MAX_RESOLVE_ATTEMPTS = 3

        /** After a choice: the players of that provider tried, and for how long, before the other providers. */
        private const val MAX_OWN_PROVIDER_ATTEMPTS = 5
        private const val OWN_PROVIDER_TIME_MS = 60_000L

        /**
         * Collects [progress] until [EpisodeNavigation.decide] picks a source, and returns it with every
         * source seen so far (the alternatives), or null when no provider has any.
         */
        suspend fun searchSources(
            progress: Flow<StreamProgress>,
            current: StreamSource,
        ): Pair<StreamSource, List<StreamSource>>? {
            var result: Pair<StreamSource, List<StreamSource>>? = null
            progress
                .transformWhile<StreamProgress, Unit> { step ->
                    when (val decision = EpisodeNavigation.decide(step.sources, step.pendingProviders, step.done, current)) {
                        is ContinuationDecision.Pick -> {
                            result = decision.source to step.sources
                            false
                        }
                        ContinuationDecision.NoneAvailable -> false
                        ContinuationDecision.Wait -> !step.done
                    }
                }
                .collect { }
            return result
        }
    }
}

/** Identity of a source across a search: its provider and its provider-local id. */
fun StreamSource.sameAs(other: StreamSource): Boolean = providerId == other.providerId && id == other.id

/** Stable key of a source, for "already tried" bookkeeping and list keys in the UI. */
val StreamSource.key: String get() = "$providerId/$id"

/** Outcome of [SourceFallback.next]. */
sealed interface FallbackResult {
    /** [source] is resolved and playable; [tried] now includes every source attempted. */
    data class Found(val source: StreamSource, val tried: Set<String>) : FallbackResult

    data class Exhausted(val tried: Set<String>, val lastError: String?) : FallbackResult
}

/** "Source suivante": walks [PlaybackRequest.alternatives] in order, skipping the sources already tried. */
object SourceFallback {

    fun remaining(request: PlaybackRequest, tried: Set<String>): List<StreamSource> =
        request.alternatives.filter { it.key !in tried && !it.sameAs(request.source) }

    fun hasNext(request: PlaybackRequest, tried: Set<String>): Boolean = remaining(request, tried).isNotEmpty()

    suspend fun next(
        request: PlaybackRequest,
        tried: Set<String>,
        resolve: suspend (StreamSource) -> ProviderResult<StreamSource>,
        /** Asked before each candidate: the ones refused are left untouched. */
        allows: (StreamSource) -> Boolean = { true },
    ): FallbackResult {
        val attempted = tried.toMutableSet().apply { add(request.source.key) }
        var lastError: String? = null
        for (candidate in remaining(request, attempted)) {
            if (!allows(candidate)) continue
            attempted += candidate.key
            when (val resolved = resolve(candidate)) {
                is ProviderResult.Success -> return FallbackResult.Found(resolved.value, attempted)
                is ProviderResult.Failure -> lastError = resolved.error.message
                ProviderResult.Unsupported -> Unit
            }
        }
        return FallbackResult.Exhausted(attempted, lastError)
    }

    /** The request after switching to [source]: every other known source stays an alternative. */
    fun switchTo(request: PlaybackRequest, source: StreamSource, startPositionMs: Long): PlaybackRequest {
        val all = listOf(request.source) + request.alternatives
        return request.copy(
            source = source,
            alternatives = all.filterNot { it.sameAs(source) }.distinctBy { it.key },
            startPositionMs = startPositionMs,
            offline = source == request.downloaded,
        )
    }
}
