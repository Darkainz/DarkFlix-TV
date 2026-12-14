package com.darkflix.tv.providers.archive

import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import java.util.Locale
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal const val ARCHIVE_PROVIDER_ID = "internet-archive"

/**
 * Slices of archive.org exposed by the provider, verified against the live API (December 2026).
 * Every query is also restricted to `mediatype:movies` and to items whose `licenseurl` declares the
 * public domain (see [BASE_FILTER]).
 */
internal object ArchiveCollections {
    /** `feature_films`: ~30 000 items, ~7 700 of them declared public domain. */
    const val FEATURE_FILMS = "feature_films"

    /** `classic_cartoons` (~40 public-domain items) and its parent `animationandcartoons` (~700). */
    val CARTOONS = listOf("classic_cartoons", "animationandcartoons")

    /**
     * archive.org has no documentary collection (`documentaries`, `documentary_films`: 0 items).
     * Documentaries are the items tagged `subject:documentary` in the film collections below.
     */
    val DOCUMENTARY_HOSTS = listOf("feature_films", "moviesandfilms", "prelinger", "usgovfilms", "wwIIarchive")

    const val BASE_FILTER = "mediatype:movies AND licenseurl:*publicdomain*"

    val MOVIE_CLAUSE = "collection:$FEATURE_FILMS"
    val CARTOON_CLAUSE = "collection:(${CARTOONS.joinToString(" OR ")})"
    val DOCUMENTARY_CLAUSE = "(subject:documentary AND collection:(${DOCUMENTARY_HOSTS.joinToString(" OR ")}))"
}

internal fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonElement?.textList(): List<String> = when (this) {
    is JsonArray -> mapNotNull { it.text() }
    is JsonPrimitive -> listOfNotNull(text())
    else -> emptyList()
}

internal fun JsonElement?.asObject(): JsonObject? = this as? JsonObject

private val YEAR_REGEX = Regex("""\b(1[89]\d{2}|20\d{2})\b""")

/** Year from `year` (int or string) or, failing that, from `date`. */
internal fun JsonObject.releaseYear(): Int? =
    sequenceOf("year", "date").firstNotNullOfOrNull { key ->
        this[key].text()?.let { YEAR_REGEX.find(it)?.value?.toInt() }
    }

/** Cartoon collections first, then the `documentary` subject tag, else movie. */
internal fun typeFrom(collections: List<String>, subjects: List<String>): MediaType {
    val lower = collections.map { it.lowercase(Locale.ROOT) }
    return when {
        ArchiveCollections.CARTOONS.any { it.lowercase(Locale.ROOT) in lower } -> MediaType.CARTOON
        subjects.flatMap { it.split(';') }.any { it.trim().lowercase(Locale.ROOT).startsWith("documentar") } ->
            MediaType.DOCUMENTARY
        else -> MediaType.MOVIE
    }
}

private val NOISE_SUBJECTS = setOf("feature films", "public domain", "movies", "film", "films", "movie")

internal fun genresFrom(subjects: List<String>): List<String> =
    subjects.flatMap { it.split(';') }
        .map { it.trim() }
        .filter { it.isNotEmpty() && it.length <= 24 && it.lowercase(Locale.ROOT) !in NOISE_SUBJECTS }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .take(4)

/** Turns an archive.org description (HTML fragment, sometimes several strings) into plain text. */
internal fun stripHtml(raw: String): String {
    val withBreaks = raw
        .replace(Regex("""(?i)<br\s*/?>|</p>|</div>|</li>"""), "\n")
        .replace(Regex("<[^>]*>"), "")
    return decodeEntities(withBreaks)
        .lines().joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private fun decodeEntities(text: String): String =
    text.replace(Regex("&#(x?)([0-9a-fA-F]+);")) { m ->
        val code = m.groupValues[2].toIntOrNull(if (m.groupValues[1].isEmpty()) 10 else 16)
        code?.takeIf { it in 1..0x10FFFF }?.let { String(Character.toChars(it)) } ?: m.value
    }
        .replace("&nbsp;", " ")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

/**
 * Runtime in minutes from the free-form `runtime` field: "20:33", "1:30:15", "5400.5" (seconds)
 * or "93 minutes". Null when unreadable.
 */
internal fun parseRuntimeMinutes(raw: String?): Int? {
    val value = raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
    val seconds: Double = when {
        value.contains("min") -> (Regex("""\d+(\.\d+)?""").find(value)?.value?.toDoubleOrNull() ?: return null) * 60
        value.contains(':') -> {
            val parts = value.split(':').map { it.trim().toDoubleOrNull() ?: return null }
            when (parts.size) {
                2 -> parts[0] * 60 + parts[1]
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                else -> return null
            }
        }
        else -> value.toDoubleOrNull() ?: return null
    }
    return ((seconds + 30) / 60).toInt().takeIf { it > 0 }
}

internal fun posterUrl(baseUrl: String, identifier: String): String = "$baseUrl/services/img/$identifier"

/** Builds a [Media] from an advancedsearch doc or the `metadata` object of /metadata. */
internal fun mediaFrom(baseUrl: String, fields: JsonObject, identifier: String): Media? {
    val title = fields["title"].text() ?: return null
    val subjects = fields["subject"].textList()
    val type = typeFrom(fields["collection"].textList(), subjects)
    val description = fields["description"].textList().joinToString("\n\n")
    return Media(
        id = "ia:$identifier",
        title = title,
        type = type,
        synopsis = stripHtml(description),
        genres = genresFrom(subjects),
        releaseYear = fields.releaseYear(),
        posterUrl = posterUrl(baseUrl, identifier),
        runtimeMinutes = parseRuntimeMinutes(fields["runtime"].text()),
        sources = listOf(ProviderRef(ARCHIVE_PROVIDER_ID, identifier)),
        isFilm = true,
    )
}

private val VIDEO_EXTENSIONS = listOf(".mp4", ".m4v")

private data class VideoFile(val name: String, val format: String, val height: Int?, val derived: Boolean) {
    /** 0 for H.264 derivatives (what TV decoders handle best), 1 for anything else in an MP4 container. */
    val codecRank: Int get() = if (format.startsWith("h.264")) 0 else 1
}

private fun JsonObject.toVideoFile(): VideoFile? {
    val name = this["name"].text() ?: return null
    val format = this["format"].text()?.lowercase(Locale.ROOT) ?: return null
    val isMp4 = VIDEO_EXTENSIONS.any { name.lowercase(Locale.ROOT).endsWith(it) }
    val isVideoFormat = format.contains("mpeg4") || format.startsWith("h.264")
    if (!isMp4 || !isVideoFormat || name.contains(".thumbs/")) return null
    return VideoFile(
        name = name,
        format = format,
        height = this["height"].text()?.toIntOrNull()?.takeIf { it > 0 },
        derived = this["source"].text() == "derivative",
    )
}

/** Download URL with every path segment percent-encoded. */
internal fun downloadUrl(baseUrl: String, identifier: String, fileName: String): String? {
    val base = baseUrl.toHttpUrlOrNull() ?: return null
    return base.newBuilder()
        .addPathSegment("download")
        .addPathSegment(identifier)
        .apply { fileName.split('/').forEach { addPathSegment(it) } }
        .build()
        .toString()
}

/** Up to [maxVariants] MP4 sources, best quality first (one per distinct height). */
internal fun streamsFromFiles(
    baseUrl: String,
    identifier: String,
    files: JsonArray,
    subtitles: List<SubtitleTrack>,
    maxVariants: Int = 3,
): List<StreamSource> =
    files.mapNotNull { it.asObject()?.toVideoFile() }
        .sortedWith(
            compareByDescending<VideoFile> { it.height ?: 0 }
                .thenBy { it.codecRank }
                .thenByDescending { it.derived },
        )
        .distinctBy { it.height }
        .take(maxVariants)
        .mapNotNull { file ->
            val url = downloadUrl(baseUrl, identifier, file.name) ?: return@mapNotNull null
            val quality = file.height?.let { "${it}p" }
            StreamSource(
                providerId = ARCHIVE_PROVIDER_ID,
                id = "$identifier/${file.name}",
                label = "Internet Archive · ${quality ?: "MP4"}",
                url = url,
                kind = StreamKind.PROGRESSIVE,
                qualityLabel = quality,
                subtitles = subtitles,
            )
        }

private val SUBTITLE_LANG_REGEX = Regex("""[._-]([a-z]{2,3})\.(srt|vtt)$""", RegexOption.IGNORE_CASE)

/** `.srt` / `.vtt` files of the item as [SubtitleTrack]s; language guessed from "name.fr.srt" patterns. */
internal fun subtitlesFromFiles(baseUrl: String, identifier: String, files: JsonArray): List<SubtitleTrack> =
    files.mapNotNull { element ->
        val name = element.asObject()?.get("name").text() ?: return@mapNotNull null
        val lower = name.lowercase(Locale.ROOT)
        val mime = when {
            lower.endsWith(".srt") -> "application/x-subrip"
            lower.endsWith(".vtt") -> "text/vtt"
            else -> return@mapNotNull null
        }
        val url = downloadUrl(baseUrl, identifier, name) ?: return@mapNotNull null
        val code = SUBTITLE_LANG_REGEX.find(name)?.groupValues?.get(1)?.lowercase(Locale.ROOT)
        val label = code?.let { Locale(it).getDisplayLanguage(Locale.FRENCH) }
            ?.takeIf { it.isNotBlank() && !it.equals(code, ignoreCase = true) }
            ?.replaceFirstChar { it.uppercase() }
            ?: "Sous-titres"
        SubtitleTrack(url = url, language = code ?: "und", label = label, mimeType = mime)
    }
