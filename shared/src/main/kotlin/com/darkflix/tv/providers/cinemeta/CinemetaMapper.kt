package com.darkflix.tv.providers.cinemeta

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import kotlinx.serialization.json.JsonPrimitive

/**
 * Conversion of Cinemeta titles into DarkFlix models. Cinemeta writes in English: the title is replaced by
 * its French name when one is known (the English one stays an alternative title), genres are translated,
 * and the synopsis stays in English, marked as such.
 */
internal object CinemetaMapper {
    const val PROVIDER_ID = "cinemeta"
    const val MOVIE = "movie"
    const val SERIES = "series"
    private const val MAX_CAST = 12
    private val IMDB_ID = Regex("""tt\d{1,10}""")
    private val YEAR = Regex("""\d{4}""")
    private val HOURS = Regex("""(\d+)\s*h""")
    private val MINUTES = Regex("""(\d+)\s*min""")

    private const val FRENCH = "fr"

    /** Cinemeta genre names, in French. A genre missing here is kept as Cinemeta writes it. */
    private val FRENCH_GENRES = mapOf(
        "Action" to "Action",
        "Adventure" to "Aventure",
        "Animation" to "Animation",
        "Biography" to "Biographie",
        "Comedy" to "Comédie",
        "Crime" to "Crime",
        "Documentary" to "Documentaire",
        "Drama" to "Drame",
        "Family" to "Familial",
        "Fantasy" to "Fantastique",
        "Film-Noir" to "Film noir",
        "Game-Show" to "Jeu télévisé",
        "History" to "Histoire",
        "Horror" to "Horreur",
        "Music" to "Musique",
        "Musical" to "Comédie musicale",
        "Mystery" to "Mystère",
        "News" to "Actualités",
        "Reality-TV" to "Téléréalité",
        "Romance" to "Romance",
        "Sci-Fi" to "Science-fiction",
        "Science Fiction" to "Science-fiction",
        "Short" to "Court métrage",
        "Sport" to "Sport",
        "Talk-Show" to "Talk-show",
        "Thriller" to "Thriller",
        "War" to "Guerre",
        "Western" to "Western",
    )

    fun imdbId(meta: CinemetaMeta): String? =
        sequenceOf(meta.imdbId, meta.id).firstOrNull { it != null && IMDB_ID.matches(it) }

    /** The French title when it is known, otherwise Cinemeta's (English) title. */
    fun preferredTitle(french: String?, original: String): String =
        french?.trim()?.takeIf(String::isNotEmpty) ?: original

    /**
     * Same kinds as the TMDB provider: Japanese animation is an anime, other animation a cartoon, and a
     * documentary a documentary; everything else is a film or a series.
     */
    fun mediaType(cinemetaType: String, genres: List<String>, country: String?): MediaType {
        val animation = genres.any { it.equals("Animation", ignoreCase = true) }
        val japanese = country?.split(',')?.any { it.trim().equals("Japan", ignoreCase = true) } == true
        return when {
            animation && japanese -> MediaType.ANIME
            genres.any { it.equals("Documentary", ignoreCase = true) } -> MediaType.DOCUMENTARY
            animation -> MediaType.CARTOON
            cinemetaType == MOVIE -> MediaType.MOVIE
            else -> MediaType.SERIES
        }
    }

    /**
     * [language] is the app's metadata language ("fr", "en"): genres are translated only in French, where
     * [frenchTitle] also replaces the English title.
     */
    fun toMedia(
        meta: CinemetaMeta,
        frenchTitle: String? = null,
        withSeasons: Boolean = false,
        language: String = FRENCH,
    ): Media? {
        val imdbId = imdbId(meta) ?: return null
        val cinemetaType = meta.type?.lowercase()?.takeIf { it == MOVIE || it == SERIES } ?: return null
        val original = meta.name?.trim()?.takeIf(String::isNotEmpty) ?: return null
        val film = cinemetaType == MOVIE
        val genres = (meta.genres.ifEmpty { meta.genre }).map(String::trim).filter(String::isNotEmpty).distinct()
        val ids = ExternalIds(tmdbId = meta.moviedbId.text()?.toLongOrNull()?.takeIf { it > 0 }?.toString(), imdbId = imdbId)
        val id = ids.canonicalKey(isFilm = film) ?: "$PROVIDER_ID:$imdbId"
        val title = preferredTitle(frenchTitle, original)
        val synopsis = meta.description?.trim().orEmpty()
        return Media(
            id = id,
            title = title,
            type = mediaType(cinemetaType, genres, meta.country),
            alternativeTitles = listOf(original).filterNot { it == title },
            synopsis = synopsis,
            synopsisLanguage = "en".takeIf { synopsis.isNotEmpty() },
            genres = if (language == FRENCH) genres.map { FRENCH_GENRES[it] ?: it }.distinct() else genres,
            releaseYear = year(meta),
            posterUrl = image(meta.poster),
            backdropUrl = image(meta.background),
            rating = meta.imdbRating.text()?.toDoubleOrNull()?.takeIf { it > 0.0 },
            runtimeMinutes = runtime(meta.runtime),
            cast = meta.cast.map(String::trim).filter(String::isNotEmpty).take(MAX_CAST).map { CastMember(it) },
            seasons = if (withSeasons && !film) seasons(meta, id) else emptyList(),
            externalIds = ids,
            sources = listOf(ProviderRef(PROVIDER_ID, imdbId, locator = cinemetaType)),
            isFilm = film,
        )
    }

    /** Seasons with their episodes; season 0 (specials) is dropped unless it is the only one, as for TMDB. */
    fun seasons(meta: CinemetaMeta, mediaId: String): List<Season> {
        val bySeason = meta.videos
            .filter { (it.season ?: -1) >= 0 && episodeNumber(it) != null }
            .groupBy { it.season!! }
        val kept = bySeason.filterKeys { it > 0 }.ifEmpty { bySeason }
        return kept.keys.sorted().map { number ->
            val seasonId = "$mediaId:s$number"
            val episodes = kept.getValue(number)
                .distinctBy { episodeNumber(it) }
                .sortedBy { episodeNumber(it) }
                .map { video -> episode(video, seasonId, number) }
            Season(
                id = seasonId,
                number = number,
                title = if (number == 0) AppStrings.get(Texts.season_specials) else AppStrings.get(Texts.season_number, number),
                episodes = episodes,
                providerId = PROVIDER_ID,
                sourceSeasonNumber = number,
                episodeCount = episodes.size,
            )
        }
    }

    private fun episode(video: CinemetaVideo, seasonId: String, season: Int): Episode {
        val number = episodeNumber(video)!!
        return Episode(
            id = "$seasonId:e$number",
            number = number,
            title = sequenceOf(video.name, video.title).firstOrNull { !it.isNullOrBlank() }?.trim() ?: AppStrings.get(Texts.episode_number, number),
            summary = sequenceOf(video.overview, video.description).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty(),
            posterUrl = video.thumbnail?.takeIf { it.startsWith("https://") },
            seasonNumber = season,
        )
    }

    private fun episodeNumber(video: CinemetaVideo): Int? = (video.episode ?: video.number)?.takeIf { it > 0 }

    private fun year(meta: CinemetaMeta): Int? =
        sequenceOf(meta.year.text(), meta.releaseInfo.text())
            .mapNotNull { it?.let(YEAR::find)?.value?.toIntOrNull() }
            .firstOrNull()

    /** "148 min", "2h 10min" or "2h" in minutes. */
    private fun runtime(value: String?): Int? {
        if (value.isNullOrBlank()) return null
        val hours = HOURS.find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val minutes = MINUTES.find(value)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        return (hours * 60 + minutes).takeIf { it > 0 }
    }

    /** Images are only accepted over https; MetaHub posters are asked in their medium size, sharp on a TV. */
    private fun image(url: String?): String? = url?.takeIf { it.startsWith("https://") }
        ?.let { if (it.startsWith("https://images.metahub.space/")) it.replace("/small/", "/medium/") else it }

    private fun JsonPrimitive?.text(): String? = this?.content?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
}
