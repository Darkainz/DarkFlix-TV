package com.darkflix.tv.ui.episodes

import com.darkflix.tv.R
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.playback.PlaybackFormatting

/** "Saison 2", or the provider's own title when it names the season ("Film", "OAV"...). */
internal fun seasonLabel(season: Season): String =
    season.title.takeIf { it.isNotBlank() }
        ?: if (season.number == 0) AppStrings.get(R.string.season_specials) else AppStrings.get(R.string.season_number, season.number)

/** "5. Le retour" or "Épisode 5" when the episode has no real title. */
internal fun episodeTitle(episode: Episode): String {
    val title = episode.title.trim()
    val generic = title.isEmpty() || PlaybackFormatting.isGenericEpisodeTitle(title, episode.number)
    return if (generic) {
        AppStrings.get(R.string.episode_number, episode.number)
    } else {
        AppStrings.get(R.string.episode_numbered_title, episode.number, title)
    }
}
