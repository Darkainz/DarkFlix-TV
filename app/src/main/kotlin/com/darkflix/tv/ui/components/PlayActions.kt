package com.darkflix.tv.ui.components

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.Season

/** Where a "Lecture" button leads. The navigation maps each case to a route. */
sealed interface PlayTarget {
    /** Source picker for a movie (no season/episode) or for one episode. */
    data class Sources(val mediaId: String, val seasonId: String? = null, val episodeId: String? = null) : PlayTarget

    /** Episode list, opened on [seasonId] when known. */
    data class Episodes(val mediaId: String, val seasonId: String? = null) : PlayTarget
}

/** Label and destination of the main play button of a title. */
data class PlayAction(val label: String, val target: PlayTarget, val isResume: Boolean = false)

/** True for titles played directly (movies, anime films), false for titles made of episodes. */
val Media.isPlayableDirectly: Boolean get() = isFilm || type == MediaType.MOVIE

/** Progress row of [episode] (inside [season]) among [progress], matched by id then by numbers. */
fun progressFor(episode: Episode, season: Season?, progress: List<WatchProgress>): WatchProgress? {
    val seasonNumber = season?.number ?: episode.seasonNumber
    return progress.firstOrNull { it.episodeId != null && it.episodeId == episode.id }
        ?: progress.firstOrNull { it.episodeNumber == episode.number && it.seasonNumber == seasonNumber }
}

/**
 * Next episode to watch in [episodes] of [season]: the latest unfinished one, else the one after the
 * latest finished one, else the first unwatched one, else the first episode.
 */
fun nextEpisodeToWatch(episodes: List<Episode>, season: Season?, progress: List<WatchProgress>): Episode? {
    if (episodes.isEmpty()) return null
    val withProgress = episodes.mapNotNull { episode -> progressFor(episode, season, progress)?.let { episode to it } }
    val latest = withProgress.maxByOrNull { it.second.updatedAt }
    if (latest != null) {
        if (!latest.second.completed) return latest.first
        val index = episodes.indexOf(latest.first)
        episodes.getOrNull(index + 1)?.let { return it }
    }
    return episodes.firstOrNull { episode -> progressFor(episode, season, progress)?.completed != true }
        ?: episodes.first()
}

/**
 * Main play action of a title, from what the library knows:
 * - a movie resumes where it stopped, otherwise starts;
 * - a series resumes the latest unfinished episode ("Reprendre S1 E3"), else moves to the episode after
 *   the latest finished one, else starts the first episode; when episodes are not loaded it opens the
 *   episode list, which loads them.
 */
fun resolvePlayAction(media: Media, progress: List<WatchProgress>): PlayAction {
    if (media.isPlayableDirectly) {
        val movieProgress = progress.firstOrNull { it.episodeNumber == null } ?: progress.maxByOrNull { it.updatedAt }
        val resumable = movieProgress != null && !movieProgress.completed && movieProgress.resumePositionMs > 0
        return PlayAction(AppStrings.get(if (resumable) R.string.play_resume else R.string.play_start), PlayTarget.Sources(media.id), isResume = resumable)
    }
    val latest = progress.filter { it.episodeNumber != null }.maxByOrNull { it.updatedAt }
    if (latest != null && !latest.completed) {
        val code = MediaFormat.episodeCode(latest.seasonNumber, latest.episodeNumber)
        val label = code?.let { AppStrings.get(R.string.play_resume_episode, it) } ?: AppStrings.get(R.string.play_resume)
        val target = if (latest.episodeId != null) {
            PlayTarget.Sources(media.id, latest.seasonId, latest.episodeId)
        } else {
            PlayTarget.Episodes(media.id, latest.seasonId)
        }
        return PlayAction(label, target, isResume = true)
    }
    if (latest != null) {
        val next = episodeAfter(media, latest)
        return if (next != null) {
            val (season, episode) = next
            PlayAction(
                MediaFormat.episodeCode(season.number, episode.number)
                    ?.let { AppStrings.get(R.string.play_episode, it) } ?: AppStrings.get(R.string.play_start),
                PlayTarget.Sources(media.id, season.id, episode.id),
            )
        } else {
            PlayAction(AppStrings.get(R.string.play_continue), PlayTarget.Episodes(media.id, latest.seasonId))
        }
    }
    val firstSeason = media.seasons.firstOrNull { it.number > 0 } ?: media.seasons.firstOrNull()
        ?: return PlayAction(AppStrings.get(R.string.play_start), PlayTarget.Episodes(media.id))
    val firstEpisode = firstSeason.episodes.firstOrNull()
        ?: return PlayAction(AppStrings.get(R.string.play_start), PlayTarget.Episodes(media.id, firstSeason.id))
    return PlayAction(AppStrings.get(R.string.play_start), PlayTarget.Sources(media.id, firstSeason.id, firstEpisode.id))
}

/** The loaded episode following [progress], possibly in the next season, or null when unknown. */
private fun episodeAfter(media: Media, progress: WatchProgress): Pair<Season, Episode>? {
    val seasonIndex = media.seasons.indexOfFirst {
        (progress.seasonId != null && it.id == progress.seasonId) || it.number == progress.seasonNumber
    }
    val season = media.seasons.getOrNull(seasonIndex) ?: return null
    val episodeIndex = season.episodes.indexOfFirst {
        (progress.episodeId != null && it.id == progress.episodeId) || it.number == progress.episodeNumber
    }
    if (episodeIndex < 0) return null
    season.episodes.getOrNull(episodeIndex + 1)?.let { return season to it }
    val nextSeason = media.seasons.getOrNull(seasonIndex + 1) ?: return null
    return nextSeason.episodes.firstOrNull()?.let { nextSeason to it }
}
