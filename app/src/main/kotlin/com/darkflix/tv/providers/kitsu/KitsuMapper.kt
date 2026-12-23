package com.darkflix.tv.providers.kitsu

import com.darkflix.tv.R
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season

/** Conversion of Kitsu resources into DarkFlix domain models. */
internal object KitsuMapper {
    const val PROVIDER_ID = "kitsu"
    private const val MAX_GENRES = 8

    fun isFilm(attributes: KitsuAttributes) = attributes.subtype.equals("movie", ignoreCase = true)

    /**
     * Title in the app [language] ("fr", "en") when Kitsu has one, otherwise the canonical title. In
     * English the English title comes first; in French the French one, then the canonical (romaji) one.
     */
    fun title(a: KitsuAttributes, language: String = FRENCH): String? = when (language) {
        ENGLISH -> listOf(a.titles["en"], a.titles["en_us"], a.canonicalTitle, a.titles["en_jp"], a.titles["ja_jp"])
        else -> listOf(a.titles["fr_fr"], a.canonicalTitle, a.titles["en"], a.titles["en_jp"], a.titles["en_us"], a.titles["ja_jp"])
    }.firstOrNull { !it.isNullOrBlank() }

    private const val FRENCH = "fr"
    private const val ENGLISH = "en"

    fun toMedia(
        resource: KitsuResource,
        categories: List<String> = emptyList(),
        withSeason: Boolean = false,
        language: String = FRENCH,
    ): Media? {
        val a = resource.attributes
        val title = title(a, language) ?: return null
        val film = isFilm(a)
        val ids = ExternalIds(kitsuId = resource.id)
        val id = ids.canonicalKey(isFilm = false) ?: "$PROVIDER_ID:${resource.id}"
        return Media(
            id = id,
            title = title,
            type = MediaType.ANIME,
            alternativeTitles = (a.titles.values + a.canonicalTitle)
                .filterNotNull().filter { it.isNotBlank() && it != title }.distinct(),
            synopsis = a.synopsis.orEmpty(),
            genres = categories.take(MAX_GENRES),
            releaseYear = a.startDate?.take(4)?.toIntOrNull(),
            posterUrl = secure(a.posterImage?.let { it.large ?: it.original ?: it.medium }),
            backdropUrl = secure(a.coverImage?.let { it.large ?: it.original ?: it.medium }),
            rating = a.averageRating?.toDoubleOrNull()?.takeIf { it > 0.0 }?.div(10.0),
            runtimeMinutes = if (film) a.episodeLength?.takeIf { it > 0 } else null,
            seasons = if (withSeason) listOf(season(resource, id)) else emptyList(),
            externalIds = ids,
            sources = listOf(ProviderRef(PROVIDER_ID, resource.id)),
            isFilm = film,
        )
    }

    private fun season(resource: KitsuResource, mediaId: String): Season {
        val a = resource.attributes
        val film = isFilm(a)
        return Season(
            id = "$mediaId:s1",
            number = 1,
            title = if (film) AppStrings.get(R.string.film) else AppStrings.get(R.string.season_number, 1),
            episodes = emptyList(),
            providerId = PROVIDER_ID,
            contentType = if (film) "Film" else "Série",
            kitsuId = resource.id,
            sourceSeasonNumber = 1,
            episodeCount = a.episodeCount,
            posterUrl = secure(a.posterImage?.let { it.large ?: it.original ?: it.medium }),
        )
    }

    fun toEpisode(resource: KitsuResource, season: Season, language: String = FRENCH): Episode? {
        val a = resource.attributes
        val number = a.number ?: return null
        return Episode(
            id = "${season.id}:e$number",
            number = number,
            title = when (language) {
                ENGLISH -> listOf(a.titles["en_us"], a.titles["en"], a.canonicalTitle, a.titles["en_jp"])
                else -> listOf(a.titles["fr_fr"], a.canonicalTitle, a.titles["en_us"], a.titles["en"], a.titles["en_jp"])
            }.firstOrNull { !it.isNullOrBlank() } ?: AppStrings.get(R.string.episode_number, number),
            durationMinutes = (a.length ?: a.episodeLength)?.takeIf { it > 0 },
            summary = (a.synopsis ?: a.description).orEmpty(),
            posterUrl = secure(a.thumbnail?.let { it.original ?: it.large ?: it.medium }),
            seasonNumber = season.number,
        )
    }

    /** Images are only accepted over https. */
    private fun secure(url: String?): String? = url?.takeIf { it.startsWith("https://") }
}
