package com.darkflix.tv.providers.streambert

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import com.darkflix.tv.domain.model.MediaType
import java.net.URI
import java.net.URLEncoder

enum class StreamBertMediaKind {
    MOVIE,
    SERIES,
    ANIME,
}

enum class StreamBertSource(
    val displayName: String,
    val host: String,
) {
    VIDSRC("VidSrc", "vsembed.su"),
    VIDFAST("Vidfast", "vidfast.vc"),
    VIDLOVE("Vidlove", "player.vidlove.cc"),
    AETHER("Aether", "aether.ist"),
    VIDRIFT("Vidrift", "embed.vidrift.net"),
    VIDNEST("Vidnest", "vidnest.fun"),
    DEVIDEOSRC("DeVideoSrc", "devideosrc.co"),
    FREMBED("Frembed", "frembed.cv"),
    KINOHUB("KinoHub", "on.kinohub.vip"),
    HIANIME("HiAnime", "hianime.fm"),
}

data class StreamBertIdentity(
    val type: StreamBertMediaKind,
    val tmdbId: Long? = null,
    val imdbId: String? = null,
    val kinopoiskId: String? = null,
    val anilistId: Long? = null,
    val season: Int? = null,
    /** Episode number in TMDB's numbering, for routes addressed by TMDB, IMDb or Kinopoisk id. */
    val episode: Int? = null,
    /** Episode number in the anime's own numbering, for routes addressed by AniList id; defaults to [episode]. */
    val animeEpisode: Int? = null,
    val language: String = "sub",
)

/** Result of evaluating one StreamBert route. Unavailable routes retain a user-facing explanation. */
data class StreamBertRoute(
    val source: StreamBertSource,
    val url: String?,
    val unavailableReason: String? = null,
) {
    val available: Boolean get() = url != null
}

fun resolveStreamBertMediaKind(
    mediaType: MediaType,
    isFilm: Boolean,
    seasonContentType: String? = null,
): StreamBertMediaKind = when {
    mediaType == MediaType.ANIME && !isFilm &&
        !seasonContentType.equals("Film", ignoreCase = true) -> StreamBertMediaKind.ANIME
    mediaType == MediaType.MOVIE || isFilm ||
        seasonContentType.equals("Film", ignoreCase = true) -> StreamBertMediaKind.MOVIE
    else -> StreamBertMediaKind.SERIES
}

fun buildStreamBertSourceUrl(source: StreamBertSource, identity: StreamBertIdentity): String? {
    if (source == StreamBertSource.HIANIME) {
        return "https://hianime.fm".takeIf { identity.type == StreamBertMediaKind.ANIME }
    }

    val url = when (identity.type) {
        StreamBertMediaKind.MOVIE -> movieUrl(source, identity)
        StreamBertMediaKind.SERIES,
        StreamBertMediaKind.ANIME -> episodeUrl(source, identity)
    } ?: return null

    val query = when (source) {
        StreamBertSource.VIDSRC -> linkedMapOf("autoplay" to "1")
        StreamBertSource.VIDFAST -> linkedMapOf(
            "autoPlay" to "true",
            "poster" to "true",
            "title" to "true",
            "pip" to "hide",
        )
        StreamBertSource.VIDLOVE -> linkedMapOf(
            "autoplay" to "true",
            "autonext" to "false",
            "tour" to "true",
            "showNextEpisode" to "false",
            "hideautonext" to "true",
            "hidenextbutton" to "true",
        )
        StreamBertSource.VIDRIFT -> linkedMapOf(
            "title" to "true",
            "hide" to "next,episodes,cast",
        )
        StreamBertSource.DEVIDEOSRC -> linkedMapOf("autoplay" to "1", "muted" to "0")
        else -> emptyMap()
    }
    if (query.isEmpty()) return url
    val separator = if ('?' in url) '&' else '?'
    val encoded = query.entries.joinToString("&") { (key, value) ->
        "$key=${URLEncoder.encode(value, Charsets.UTF_8.name())}"
    }
    return "$url$separator$encoded"
}

fun isAllowedStreamBertSourceUrl(url: String): Boolean {
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase() ?: return false
    return uri.scheme.equals("https", ignoreCase = true) &&
        uri.userInfo == null &&
        (uri.port == -1 || uri.port == 443) &&
        StreamBertSource.entries.any { source ->
            host == source.host || host.endsWith(".${source.host}")
        }
}

private fun movieUrl(source: StreamBertSource, identity: StreamBertIdentity): String? {
    val tmdbId = identity.tmdbId.positiveId()
    return when (source) {
        StreamBertSource.VIDSRC -> tmdbId?.let { "https://vsembed.su/embed/movie/$it" }
        StreamBertSource.VIDFAST -> tmdbId?.let { "https://vidfast.vc/movie/$it" }
        StreamBertSource.VIDLOVE -> tmdbId?.let { "https://player.vidlove.cc/embed/movie/$it" }
        StreamBertSource.AETHER -> tmdbId?.let { "https://aether.ist/media/tmdb-movie-$it" }
        StreamBertSource.VIDRIFT -> tmdbId?.let { "https://embed.vidrift.net/embed/movie/$it" }
        StreamBertSource.VIDNEST -> tmdbId?.let { "https://vidnest.fun/movie/$it" }
        StreamBertSource.DEVIDEOSRC -> identity.imdbId.validImdbId()
            ?.let { "https://devideosrc.co/custom/movie/$it" }
        StreamBertSource.FREMBED -> tmdbId?.let { "https://frembed.cv/embed/movie/$it" }
        StreamBertSource.KINOHUB -> identity.kinopoiskId.validNumericId()
            ?.let { "https://on.kinohub.vip/movie/$it" }
        StreamBertSource.HIANIME -> null
    }
}

private fun episodeUrl(source: StreamBertSource, identity: StreamBertIdentity): String? {
    val season = identity.season.positiveId() ?: return null
    val episode = identity.episode.positiveId() ?: return null
    val tmdbId = identity.tmdbId.positiveId()
    return when (source) {
        StreamBertSource.VIDSRC -> tmdbId?.let { "https://vsembed.su/embed/tv/$it/$season/$episode" }
        StreamBertSource.VIDFAST -> tmdbId?.let { "https://vidfast.vc/tv/$it/$season/$episode" }
        StreamBertSource.VIDLOVE -> tmdbId?.let { "https://player.vidlove.cc/embed/tv/$it/$season/$episode" }
        StreamBertSource.AETHER -> tmdbId?.let { "https://aether.ist/media/tmdb-tv-$it/$season/$episode" }
        StreamBertSource.VIDRIFT -> tmdbId?.let { "https://embed.vidrift.net/embed/tv/$it/$season/$episode" }
        StreamBertSource.VIDNEST -> when (identity.type) {
            StreamBertMediaKind.ANIME -> {
                val language = identity.language.takeIf { it == "sub" || it == "dub" } ?: return null
                val animeEpisode = identity.animeEpisode.positiveId() ?: episode
                identity.anilistId.positiveId()?.let { "https://vidnest.fun/anime/$it/$animeEpisode/$language" }
            }
            StreamBertMediaKind.SERIES -> tmdbId?.let { "https://vidnest.fun/tv/$it/$season/$episode" }
            StreamBertMediaKind.MOVIE -> null
        }
        StreamBertSource.DEVIDEOSRC -> identity.imdbId.validImdbId()
            ?.let { "https://devideosrc.co/custom/serial/$it/$season/$episode" }
        StreamBertSource.FREMBED -> tmdbId?.let { "https://frembed.cv/embed/serie/$it?sa=$season&epi=$episode" }
        StreamBertSource.KINOHUB,
        StreamBertSource.HIANIME -> null
    }
}

internal fun unavailableStreamBertReason(
    source: StreamBertSource,
    identity: StreamBertIdentity,
    tmdbConfigured: Boolean,
): String = when {
    source == StreamBertSource.HIANIME && identity.type != StreamBertMediaKind.ANIME ->
        AppStrings.get(R.string.streambert_hianime_anime_only)
    source == StreamBertSource.KINOHUB && identity.type != StreamBertMediaKind.MOVIE ->
        AppStrings.get(R.string.streambert_kinohub_movie_only)
    source == StreamBertSource.VIDNEST && identity.type == StreamBertMediaKind.MOVIE ->
        AppStrings.get(R.string.streambert_vidnest_no_movie)
    source == StreamBertSource.HIANIME ->
        AppStrings.get(R.string.streambert_no_route)
    identity.type != StreamBertMediaKind.MOVIE && source != StreamBertSource.VIDNEST &&
        (identity.season == null || identity.episode == null || identity.season <= 0 || identity.episode <= 0) ->
        AppStrings.get(R.string.streambert_no_episode_ids)
    source == StreamBertSource.VIDNEST && identity.type == StreamBertMediaKind.ANIME &&
        (identity.episode == null || identity.episode <= 0) ->
        AppStrings.get(R.string.streambert_no_episode_id)
    source == StreamBertSource.VIDNEST && identity.type == StreamBertMediaKind.ANIME &&
        identity.anilistId.positiveId() == null ->
        AppStrings.get(R.string.streambert_no_anilist)
    source == StreamBertSource.DEVIDEOSRC && identity.imdbId.validImdbId() == null ->
        AppStrings.get(R.string.streambert_no_imdb)
    source == StreamBertSource.KINOHUB && identity.kinopoiskId.validNumericId() == null ->
        AppStrings.get(R.string.streambert_no_kinopoisk)
    identity.tmdbId.positiveId() == null && !tmdbConfigured &&
        source in setOf(
            StreamBertSource.VIDSRC,
            StreamBertSource.VIDFAST,
            StreamBertSource.VIDLOVE,
            StreamBertSource.AETHER,
            StreamBertSource.VIDRIFT,
            StreamBertSource.FREMBED,
            StreamBertSource.VIDNEST,
        ) ->
        AppStrings.get(R.string.streambert_needs_tmdb)
    identity.tmdbId.positiveId() == null &&
        source in setOf(
            StreamBertSource.VIDSRC,
            StreamBertSource.VIDFAST,
            StreamBertSource.VIDLOVE,
            StreamBertSource.AETHER,
            StreamBertSource.VIDRIFT,
            StreamBertSource.FREMBED,
            StreamBertSource.VIDNEST,
        ) ->
        AppStrings.get(R.string.streambert_no_tmdb_match)
    else -> AppStrings.get(R.string.streambert_no_route)
}

private fun Long?.positiveId(): Long? = this?.takeIf { it > 0L }
private fun Int?.positiveId(): Int? = this?.takeIf { it > 0 }

private fun String?.validImdbId(): String? = this?.takeIf { Regex("""tt\d+""").matches(it) }
private fun String?.validNumericId(): String? =
    this?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.toLongOrNull()?.let { id -> id > 0 } == true }
