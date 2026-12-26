package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.getOrNull

/** What the user asked to play: a movie (no season/episode) or one episode of a season. */
data class PlaybackTarget(
    val media: Media,
    /** The season with its episodes loaded, so the player can move to the adjacent episode. */
    val season: Season?,
    val episode: Episode?,
)

sealed interface PlaybackTargetResult {
    data class Found(val target: PlaybackTarget) : PlaybackTargetResult
    data object MediaNotFound : PlaybackTargetResult
    data class EpisodeNotFound(val message: String) : PlaybackTargetResult
}

/**
 * Rebuilds a [PlaybackTarget] from navigation ids. Library snapshots strip seasons, so when the season
 * or the episode is missing it asks the providers ([ProviderManager.details] then
 * [ProviderManager.episodes]).
 */
class PlaybackTargetLoader(
    private val findMedia: suspend (String) -> Media?,
    private val providerManager: ProviderManager,
) {
    suspend fun load(mediaId: String, seasonId: String?, episodeId: String?): PlaybackTargetResult {
        val known = findMedia(mediaId) ?: return PlaybackTargetResult.MediaNotFound
        if (seasonId == null && episodeId == null) return PlaybackTargetResult.Found(PlaybackTarget(known, null, null))

        var media = known
        var season = findSeason(media, seasonId, episodeId)
        if (season == null) {
            media = providerManager.details(known, enrich = false).getOrNull()?.let { mergeSeasons(known, it) } ?: known
            season = findSeason(media, seasonId, episodeId)
                ?: return PlaybackTargetResult.EpisodeNotFound(AppStrings.get(Texts.season_not_found))
        }
        if (episodeId == null) return PlaybackTargetResult.Found(PlaybackTarget(media, season, null))

        var episodes = season.episodes
        if (episodes.none { it.id == episodeId }) {
            episodes = when (val loaded = providerManager.episodes(media, season)) {
                is ProviderResult.Success -> loaded.value
                is ProviderResult.Failure -> return PlaybackTargetResult.EpisodeNotFound(loaded.error.message)
                ProviderResult.Unsupported -> emptyList()
            }
        }
        val episode = episodes.firstOrNull { it.id == episodeId }
            ?: return PlaybackTargetResult.EpisodeNotFound(AppStrings.get(Texts.episode_not_found))
        val completeSeason = season.copy(episodes = episodes)
        val completeMedia = media.copy(seasons = media.seasons.map { if (it.id == completeSeason.id) completeSeason else it })
        return PlaybackTargetResult.Found(PlaybackTarget(completeMedia, completeSeason, episode))
    }

    /** Episodes of [season], loading them when the season came without any. */
    suspend fun episodesOf(media: Media, season: Season): List<Episode> {
        if (season.episodes.isNotEmpty()) return season.episodes
        return providerManager.episodes(media, season).getOrNull().orEmpty()
    }

    private fun findSeason(media: Media, seasonId: String?, episodeId: String?): Season? =
        if (seasonId != null) {
            media.seasons.firstOrNull { it.id == seasonId }
        } else {
            media.seasons.firstOrNull { season -> season.episodes.any { it.id == episodeId } }
        }

    /** Keeps the id of the known item (navigation key) and takes the seasons of the detailed one. */
    private fun mergeSeasons(known: Media, detailed: Media): Media =
        if (detailed.seasons.isEmpty()) known else known.copy(seasons = detailed.seasons)
}
