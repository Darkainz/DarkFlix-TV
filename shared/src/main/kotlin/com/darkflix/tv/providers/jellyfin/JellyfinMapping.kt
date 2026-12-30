package com.darkflix.tv.providers.jellyfin

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.CastMember
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import java.text.Normalizer
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

internal const val JELLYFIN_PROVIDER_ID = "jellyfin"

/** Fields requested on item lists. Only valid Jellyfin `ItemFields` values (unknown ones make the server answer 400). */
internal const val LIST_FIELDS = "Overview,Genres,ProviderIds"
internal const val DETAIL_FIELDS = "Overview,Genres,ProviderIds,People"

private const val TICKS_PER_MINUTE = 600_000_000L

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
internal fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
internal fun JsonElement?.asArray(): JsonArray? = this as? JsonArray
internal fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull
internal fun JsonElement?.double(): Double? = (this as? JsonPrimitive)?.doubleOrNull
internal fun JsonElement?.long(): Long? = (this as? JsonPrimitive)?.longOrNull
internal fun JsonElement?.bool(): Boolean? = (this as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull()
internal fun JsonElement?.textList(): List<String> = asArray()?.mapNotNull { it.text() }.orEmpty()

/** `Items` of a BaseItemDtoQueryResult, or the array itself (the Shows endpoints wrap it the same way). */
internal fun JsonElement.items(): List<JsonObject>? =
    (asObject()?.get("Items") as? JsonArray ?: this as? JsonArray)?.mapNotNull { it.asObject() }

/** ProviderIds keys are case-insensitive in Jellyfin ("Tmdb", "Imdb", sometimes "tmdb"). */
internal fun JsonObject.providerId(name: String): String? =
    this["ProviderIds"].asObject()?.entries?.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value.text()

internal fun JsonObject.externalIds(): ExternalIds = ExternalIds(tmdbId = providerId("Tmdb"), imdbId = providerId("Imdb"))

/** Type from the Jellyfin item kind and genres: Anime / Documentary / Animation genres refine movie and series. */
internal fun mediaTypeOf(kind: String?, genres: List<String>): MediaType? {
    if (kind != "Movie" && kind != "Series") return null
    val lower = genres.map { it.lowercase(Locale.ROOT) }
    return when {
        "anime" in lower -> MediaType.ANIME
        "documentary" in lower || "documentaire" in lower -> MediaType.DOCUMENTARY
        "animation" in lower -> MediaType.CARTOON
        kind == "Movie" -> MediaType.MOVIE
        else -> MediaType.SERIES
    }
}

internal fun ticksToMinutes(ticks: Long?): Int? = ticks?.let { (it / TICKS_PER_MINUTE).toInt() }?.takeIf { it > 0 }

/**
 * Maps a BaseItemDto (Movie or Series) to [Media]. The id is the TMDB/IMDb canonical key so the merger
 * and the library see the same title across providers; "jellyfin:<itemId>" when the server knows no id.
 * The key is derived from the Jellyfin kind (Movie -> `tmdb:movie:`, Series -> `tmdb:tv:`), not from the
 * refined [MediaType], because a documentary or cartoon film is still a TMDB movie.
 */
internal fun mediaFrom(server: JellyfinServer, item: JsonObject, seasons: List<Season> = emptyList()): Media? {
    val itemId = item["Id"].text() ?: return null
    val title = item["Name"].text() ?: return null
    val kind = item["Type"].text()
    val genres = item["Genres"].textList()
    val type = mediaTypeOf(kind, genres) ?: return null
    val ids = item.externalIds()
    val backdropTag = item["BackdropImageTags"].asArray()?.firstOrNull().text()
    return Media(
        id = ids.canonicalKey(isFilm = kind == "Movie") ?: "jellyfin:$itemId",
        title = title,
        type = type,
        alternativeTitles = listOfNotNull(item["OriginalTitle"].text()?.takeIf { it != title }),
        synopsis = item["Overview"].text().orEmpty(),
        genres = genres,
        releaseYear = item["ProductionYear"].int(),
        posterUrl = server.imageUrl(itemId, "Primary", item["ImageTags"].asObject()?.get("Primary").text()),
        backdropUrl = server.imageUrl(itemId, "Backdrop", backdropTag, index = 0),
        rating = item["CommunityRating"].double()?.takeIf { it > 0 },
        runtimeMinutes = ticksToMinutes(item["RunTimeTicks"].long()),
        cast = castFrom(server, item),
        seasons = seasons,
        externalIds = ids,
        sources = listOf(ProviderRef(JELLYFIN_PROVIDER_ID, itemId)),
        isFilm = kind == "Movie",
    )
}

private fun castFrom(server: JellyfinServer, item: JsonObject): List<CastMember> =
    item["People"].asArray().orEmpty().mapNotNull { element ->
        val person = element.asObject() ?: return@mapNotNull null
        if (person["Type"].text() != "Actor") return@mapNotNull null
        val name = person["Name"].text() ?: return@mapNotNull null
        val photo = person["Id"].text()?.let { server.imageUrl(it, "Primary", person["PrimaryImageTag"].text()) }
        CastMember(name = name, role = person["Role"].text(), photoUrl = photo)
    }

internal fun seasonFrom(server: JellyfinServer, item: JsonObject): Season? {
    val id = item["Id"].text() ?: return null
    val number = item["IndexNumber"].int() ?: 0
    return Season(
        id = "$JELLYFIN_PROVIDER_ID:$id",
        number = number,
        title = item["Name"].text() ?: AppStrings.get(Texts.season_number, number),
        episodes = emptyList(),
        providerId = JELLYFIN_PROVIDER_ID,
        language = "",
        episodeCount = item["ChildCount"].int(),
        posterUrl = server.imageUrl(id, "Primary", item["ImageTags"].asObject()?.get("Primary").text()),
    )
}

internal fun episodeFrom(server: JellyfinServer, item: JsonObject): Episode? {
    val id = item["Id"].text() ?: return null
    val number = item["IndexNumber"].int() ?: return null
    return Episode(
        id = "$JELLYFIN_PROVIDER_ID:$id",
        number = number,
        title = item["Name"].text() ?: AppStrings.get(Texts.episode_number, number),
        durationMinutes = ticksToMinutes(item["RunTimeTicks"].long()),
        summary = item["Overview"].text().orEmpty(),
        sourceReference = id,
        posterUrl = server.imageUrl(id, "Primary", item["ImageTags"].asObject()?.get("Primary").text()),
        seasonNumber = item["ParentIndexNumber"].int(),
    )
}

/** Lower-case letters and digits only, accents removed: "Amélie" == "amelie!". */
internal fun normalizeTitle(title: String): String =
    Normalizer.normalize(title, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(Locale.ROOT)
        .filter { it.isLetterOrDigit() }

/**
 * Direct-play and HLS sources for every MediaSource of [itemId] (at most [MAX_SOURCES] versions), with the
 * external subtitles of each version attached.
 */
internal fun streamsFrom(server: JellyfinServer, itemId: String, mediaSources: List<JsonObject>): List<StreamSource> =
    mediaSources.take(MAX_SOURCES).flatMap { source ->
        val sourceId = source["Id"].text() ?: return@flatMap emptyList()
        val streams = source["MediaStreams"].asArray().orEmpty().mapNotNull { it.asObject() }
        val quality = streams.firstOrNull { it["Type"].text() == "Video" }?.get("Height").int()?.let { "${it}p" }
        val subtitles = subtitlesFrom(server, itemId, sourceId, streams)
        val audioTracks = streams.filter { it["Type"].text() == "Audio" }
        val defaultAudioLanguages = (audioTracks.firstOrNull { it["IsDefault"].bool() == true } ?: audioTracks.firstOrNull())
            ?.let { listOfNotNull(it["Language"].text()) }.orEmpty()
        val directLanguage = com.darkflix.tv.download.SourceMetadataParser.fromAudioTracks(
            audioTracks.mapNotNull { it["Language"].text() },
            subtitles.map { it.language },
        )
        val hlsLanguage = com.darkflix.tv.download.SourceMetadataParser.fromAudioTracks(
            defaultAudioLanguages,
            subtitles.map { it.language },
        )
        val versionName = source["Name"].text()
        val direct = StreamSource(
            providerId = JELLYFIN_PROVIDER_ID,
            id = "$JELLYFIN_PROVIDER_ID:$itemId:$sourceId:direct",
            label = listOfNotNull(AppStrings.get(Texts.jellyfin_direct_play), versionName.takeIf { mediaSources.size > 1 }).joinToString(" · "),
            url = server.url(
                "Videos", itemId, "stream",
                query = listOf("static" to "true", "MediaSourceId" to sourceId),
            ).toString(),
            kind = StreamKind.PROGRESSIVE,
            qualityLabel = quality,
            language = directLanguage,
            subtitles = subtitles,
            headers = server.authHeaders,
        )
        val hls = StreamSource(
            providerId = JELLYFIN_PROVIDER_ID,
            id = "$JELLYFIN_PROVIDER_ID:$itemId:$sourceId:hls",
            label = listOfNotNull(AppStrings.get(Texts.jellyfin_transcoded), versionName.takeIf { mediaSources.size > 1 }).joinToString(" · "),
            url = server.url(
                "Videos", itemId, "master.m3u8",
                query = listOf("MediaSourceId" to sourceId, "VideoCodec" to "h264", "AudioCodec" to "aac"),
            ).toString(),
            kind = StreamKind.HLS,
            qualityLabel = quality,
            language = hlsLanguage,
            subtitles = subtitles,
            headers = server.authHeaders,
        )
        if (source["SupportsTranscoding"].bool() == false) listOf(direct) else listOf(direct, hls)
    }

private const val MAX_SOURCES = 3

/** External subtitle streams as WebVTT tracks (Jellyfin converts on the fly). Embedded ones are left to the player. */
private fun subtitlesFrom(server: JellyfinServer, itemId: String, sourceId: String, streams: List<JsonObject>): List<SubtitleTrack> =
    streams.filter { it["Type"].text() == "Subtitle" && it["IsExternal"].bool() == true }
        .mapNotNull { stream ->
            val index = stream["Index"].int() ?: return@mapNotNull null
            val language = stream["Language"].text() ?: "und"
            SubtitleTrack(
                url = server.url(
                    "Videos", itemId, sourceId, "Subtitles", index.toString(), "0", "Stream.vtt",
                    query = listOf("api_key" to server.apiKeyForSubtitles),
                ).toString(),
                language = language,
                label = stream["DisplayTitle"].text() ?: stream["Title"].text() ?: language,
                mimeType = "text/vtt",
            )
        }
