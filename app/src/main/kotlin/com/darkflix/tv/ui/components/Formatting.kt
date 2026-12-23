package com.darkflix.tv.ui.components

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import com.darkflix.tv.data.library.WatchProgress
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.Season
import java.util.Locale

/** Pure, unit-tested text formatting shared by every screen, in the app language. */
object MediaFormat {
    private const val SEPARATOR = " · "

    /** "1 h 52 min", "45 min", or null when unknown. */
    fun runtime(minutes: Int?): String? {
        if (minutes == null || minutes <= 0) return null
        val hours = minutes / 60
        val rest = minutes % 60
        return when {
            hours == 0 -> AppStrings.get(R.string.runtime_minutes, rest)
            rest == 0 -> AppStrings.get(R.string.runtime_hours, hours)
            else -> AppStrings.get(R.string.runtime_hours_minutes, hours, rest.toString().padStart(2, '0'))
        }
    }

    /** "★ 8,4" (French decimal comma), or null when unknown. */
    fun rating(value: Double?): String? {
        if (value == null || value <= 0.0) return null
        return AppStrings.get(R.string.rating, value)
    }

    /** "2021 · Série · 2 h 15 min · ★ 8,4 · Action, Drame": only the known facts. */
    fun metadataLine(media: Media): String = listOfNotNull(
        media.releaseYear?.toString(),
        media.badgeLabel,
        runtime(media.runtimeMinutes),
        rating(media.rating),
        media.genres.take(MAX_GENRES).joinToString(", ").ifBlank { null },
    ).joinToString(SEPARATOR)

    /** "S2 E5", "E5" without a season, or null for a movie. */
    fun episodeCode(seasonNumber: Int?, episodeNumber: Int?): String? = when {
        episodeNumber == null -> null
        seasonNumber == null -> "E$episodeNumber"
        else -> "S$seasonNumber E$episodeNumber"
    }

    /** "12 min restantes", "1 h 05 restantes", "Moins d’une minute restante". */
    fun remaining(remainingMs: Long): String {
        val minutes = remainingMs / 60_000
        return when {
            minutes < 1 -> AppStrings.get(R.string.remaining_less_than_minute)
            minutes < 60 -> AppStrings.get(R.string.remaining_minutes, minutes.toInt())
            else -> AppStrings.get(R.string.remaining_hours, (minutes / 60).toInt(), (minutes % 60).toString().padStart(2, '0'))
        }
    }

    /** "S2 E5 · 12 min restantes" for an episode, "12 min restantes" for a movie, "Terminé" when done. */
    fun progressLabel(progress: WatchProgress): String {
        val code = episodeCode(progress.seasonNumber, progress.episodeNumber)
        val tail = if (progress.completed) AppStrings.get(R.string.progress_finished) else remaining(progress.remainingMs)
        return listOfNotNull(code, tail).joinToString(SEPARATOR)
    }

    /** Masked form of a secret setting: never shows the value, only that one is set. */
    fun maskSecret(value: String?): String = if (value.isNullOrEmpty()) AppStrings.get(R.string.value_not_set) else "••••••••"

    /** Value shown in Settings for a config field. */
    fun configDisplay(value: String?, secret: Boolean): String =
        if (secret) maskSecret(value) else value?.takeIf { it.isNotBlank() } ?: AppStrings.get(R.string.value_not_set)

    private const val MAX_GENRES = 3
}

/** Only http(s) images are loaded; other schemes (file:, content:, javascript:) are ignored. */
fun isLoadableImageUrl(url: String?): Boolean =
    url != null && (url.startsWith("https://") || url.startsWith("http://"))

/** Poster candidates, best first: provider poster, catalogue poster, then the backdrop. */
fun posterUrls(media: Media): List<String> =
    listOfNotNull(media.posterUrl, media.catalogPosterUrl, media.backdropUrl).filter(::isLoadableImageUrl).distinct()

/** Landscape artwork candidates, best first: backdrop, then poster. */
fun backdropUrls(media: Media): List<String> =
    listOfNotNull(media.backdropUrl, media.posterUrl, media.catalogPosterUrl).filter(::isLoadableImageUrl).distinct()

/**
 * Episode thumbnail fallback chain (kept from the LiliWatch episode list): the episode still, then each
 * provider fallback, then the season poster and the title backdrop.
 */
fun episodeThumbnailUrls(episode: Episode, season: Season?, media: Media?): List<String> =
    (listOfNotNull(episode.posterUrl) + episode.fallbackPosterUrls + listOfNotNull(season?.posterUrl, media?.backdropUrl))
        .filter(::isLoadableImageUrl)
        .distinct()
