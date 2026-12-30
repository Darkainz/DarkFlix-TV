package com.darkflix.tv.providers.animesama

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.catalog.AnimeSamaEpisode
import com.darkflix.tv.data.catalog.AnimeSamaSeason
import com.darkflix.tv.data.catalog.isAnimeSamaCatalogUrl
import com.darkflix.tv.data.metadata.KitsuMetadata
import com.darkflix.tv.data.metadata.MetadataProvider
import com.darkflix.tv.data.metadata.matchKitsuSeasonMetadata
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.StreamKind
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

/** Provider id persisted in the database and in navigation keys. Never rename it. */
internal const val ANIME_SAMA_ID = "anime-sama"

/** Source of episode thumbnails by title and season (TMDB in the app, a lambda in tests). */
internal fun interface EpisodeThumbnailSource {
    suspend fun thumbnails(title: String, alternativeTitles: List<String>, seasonNumber: Int): Map<Int, String>
}

/** Stable season id, independent of how the title was merged: `anime-sama:<slug>:<path>`. */
internal fun catalogSeasonId(slug: String, seasonUrl: String): String =
    "$ANIME_SAMA_ID:$slug:${seasonUrl.substringAfter("/catalogue/").substringAfter('/').trim('/').replace('/', '-')}"

/**
 * Finds the Kitsu entry matching one Anime-Sama season: first among the candidates already loaded for
 * the title, then through a dedicated "<title> Season N" search.
 */
internal suspend fun resolveKitsuSeason(
    animeTitle: String,
    season: AnimeSamaSeason,
    candidates: List<KitsuMetadata>,
    metadataProvider: MetadataProvider,
): KitsuMetadata? {
    matchKitsuSeasonMetadata(
        animeTitle = animeTitle,
        seasonNumber = season.seasonNumber,
        seasonTitle = season.name,
        contentType = season.contentType,
        candidates = candidates,
    )?.let { return it }

    val seasonQuery = when {
        season.contentType == "Film" -> {
            val filmNumber = Regex("\\d+").find(season.name)?.value
            if (filmNumber != null) "$animeTitle $filmNumber" else "$animeTitle ${season.name}"
        }
        season.seasonNumber != null -> "$animeTitle Season ${season.seasonNumber}"
        else -> "$animeTitle ${season.name}"
    }
    val directMatches = safely(emptyList()) { metadataProvider.searchAll(seasonQuery) }
    return matchKitsuSeasonMetadata(
        animeTitle = animeTitle,
        seasonNumber = season.seasonNumber,
        seasonTitle = season.name,
        contentType = season.contentType,
        candidates = directMatches,
        directSeasonSearch = true,
    )
}

/** Builds the episodes of a season from the site's references, enriched with Kitsu/TMDB thumbnails. */
internal suspend fun buildEpisodeArtwork(
    seasonId: String,
    title: String,
    alternativeTitles: List<String>,
    season: AnimeSamaSeason,
    episodes: List<AnimeSamaEpisode>,
    kitsuId: String?,
    catalogPosterUrl: String?,
    metadataProvider: MetadataProvider,
    thumbnailSource: EpisodeThumbnailSource,
): List<Episode> {
    if (episodes.isEmpty()) return emptyList()

    val kitsuThumbnails = kitsuId?.let { id ->
        safely(emptyList()) { metadataProvider.episodes(id) }
            .mapNotNull { item -> item.thumbnailUrl?.let { item.number to it } }
            .toMap()
    }.orEmpty()
    val seasonNumber = season.seasonNumber
    val tmdbThumbnails = if (season.contentType == "Série" &&
        seasonNumber != null &&
        episodes.any { it.number !in kitsuThumbnails }
    ) {
        safely(emptyMap()) { thumbnailSource.thumbnails(title, alternativeTitles, seasonNumber) }
    } else {
        emptyMap()
    }

    return episodes.map { episode ->
        val kitsuThumbnail = kitsuThumbnails[episode.number]
        val tmdbThumbnail = tmdbThumbnails[episode.number]
        val primaryThumbnail = kitsuThumbnail ?: tmdbThumbnail
        val fallbackThumbnails = buildList {
            if (kitsuThumbnail != null) tmdbThumbnail?.let(::add)
            catalogPosterUrl?.let(::add)
        }.filterNot { it == primaryThumbnail }.distinct()

        Episode(
            id = "$seasonId:e${episode.number}",
            number = episode.number,
            title = AppStrings.get(Texts.episode_number, episode.number),
            sourceReference = episode.reference,
            posterUrl = primaryThumbnail,
            fallbackPosterUrls = fallbackThumbnails,
        )
    }
}

/**
 * Picks the Anime-Sama season answering a stream request.
 *
 * - A season already owned by Anime-Sama is used as is.
 * - A film request takes the "Film" season.
 * - Otherwise the title was merged with another catalogue (TMDB, Kitsu): its season is matched by number
 *   against the "Série" seasons only (films and OAV never share the numbering).
 */
internal fun matchSeasonForRequest(seasons: List<Season>, requested: Season?, wantsFilm: Boolean): Season? {
    if (requested?.providerId == ANIME_SAMA_ID && requested.sourceUrl != null) return requested
    if (wantsFilm || requested?.contentType == "Film") {
        val films = seasons.filter { it.contentType == "Film" }
        if (requested != null && films.size > 1) {
            val wantedNumber = movieNumberOf(requested.title)
                ?: (requested.sourceSeasonNumber ?: requested.number).takeIf { it in 1..50 }
            wantedNumber?.let { number ->
                films.firstOrNull { movieNumberOf(it.title) == number }?.let { return it }
            }
        }
        return films.firstOrNull()
    }
    if (requested == null) return seasons.firstOrNull { it.contentType == "Film" }
    if (requested.contentType == "OAV") {
        val oavs = seasons.filter { it.contentType == "OAV" }
        return oavs.firstOrNull { (it.sourceSeasonNumber ?: it.number) == requested.number }
            ?: oavs.firstOrNull { it.title.trim().equals(requested.title.trim(), ignoreCase = true) }
            ?: oavs.firstOrNull()
    }
    return seasons.firstOrNull { season ->
        season.contentType == "Série" && (season.sourceSeasonNumber ?: season.number) == requested.number
    }
}

private fun movieNumberOf(title: String): Int? {
    val explicit = Regex("""(?:film|movie)\s*([0-9]{1,2})(?![0-9])""", RegexOption.IGNORE_CASE)
        .find(title)?.groupValues?.get(1)?.toIntOrNull()
    if (explicit != null) return explicit
    val trimmed = title.trim()
    return trimmed.toIntOrNull()?.takeIf { it in 1..50 }
}

/** `[Episode 62 à 143]` or `[Episode 1156 à ...]` in a season name: the absolute episodes the page holds. */
private val EPISODE_RANGE = Regex("""\[\s*[ÉEé]pisodes?\s+(\d+)\s*(?:à|a|-)\s*(\d+|\.{2,}|…)?\s*]""", RegexOption.IGNORE_CASE)

/**
 * The season of [seasons] holding the absolute episode [number], with the number of that episode inside the
 * season page, or null when no season names its episode range.
 *
 * Kitsu lists a long series as one season numbered from its first episode, while Anime-Sama splits it into
 * sagas named after their range ("Saga 2 Alabasta [Episode 62 à 143]") whose pages number their own episodes
 * from 1. An open range ("[Episode 1156 à ...]") runs to the end.
 */
internal fun locateAbsoluteEpisode(seasons: List<Season>, number: Int): Pair<Season, Int>? {
    for (season in seasons) {
        if (season.contentType != "Série") continue
        val range = EPISODE_RANGE.find(season.title) ?: continue
        val first = range.groupValues[1].toIntOrNull() ?: continue
        val last = range.groupValues[2].toIntOrNull()
        if (number >= first && (last == null || number <= last)) return season to (number - first + 1)
    }
    return null
}

/** Opaque payload carried by [com.darkflix.tv.provider.StreamSource.resolverKey]. */
internal data class ResolverKey(val seasonUrl: String, val episodeNumber: Int, val referenceId: String) {
    fun encode(): String = listOf(enc(seasonUrl), episodeNumber.toString(), enc(referenceId)).joinToString("|")

    companion object {
        fun decode(key: String): ResolverKey? {
            val parts = key.split("|")
            if (parts.size != 3) return null
            val seasonUrl = dec(parts[0]) ?: return null
            val episode = parts[1].toIntOrNull()?.takeIf { it >= 1 } ?: return null
            val reference = dec(parts[2])?.takeIf { it.isNotBlank() } ?: return null
            if (!isAnimeSamaCatalogUrl(seasonUrl)) return null
            return ResolverKey(seasonUrl, episode, reference)
        }

        private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
        private fun dec(value: String) = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrNull()
    }
}

/** HLS for `.m3u8`, DASH for `.mpd`, progressive for known video files (path only), web embed otherwise. */
internal fun classifyStreamUrl(url: String): StreamKind {
    val path = runCatching { URI(url).path }.getOrNull().orEmpty().lowercase()
    return when {
        path.endsWith(".m3u8") -> StreamKind.HLS
        path.endsWith(".mpd") -> StreamKind.DASH
        path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".webm") ||
            path.endsWith(".mov") || path.endsWith(".mkv") -> StreamKind.PROGRESSIVE
        else -> StreamKind.WEB_EMBED
    }
}

/** `scheme://host[:port]` of [url], or null. */
internal fun originOf(url: String): String? {
    val uri = runCatching { URI(url) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host ?: return null
    return if (uri.port == -1) "$scheme://$host" else "$scheme://$host:${uri.port}"
}

/** Language label shown on a source: "VOSTFR" or "VF" when the site language maps to one, else as is. */
internal fun languageLabel(language: String): String =
    com.darkflix.tv.domain.model.catalogVersionOption(language) ?: language
