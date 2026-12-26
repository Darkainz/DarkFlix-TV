package com.darkflix.tv.providers.anibridge

import com.darkflix.tv.domain.model.TmdbEpisodeRange
import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedReader
import java.io.IOException
import java.io.Reader

/**
 * TMDB ids of one MyAnimeList entry: its film, or the TMDB show and where each of its episodes is in that
 * show's seasons. A long anime is one entry that TMDB splits into seasons; a later season of an anime is its
 * own entry that TMDB may count inside an earlier season.
 */
data class AnimeTmdbIds(
    val movieId: Long? = null,
    val showId: Long? = null,
    val episodeRanges: List<TmdbEpisodeRange> = emptyList(),
)

/** MyAnimeList id to TMDB ids. */
interface AnimeIdMappings {
    /** Starts loading the table in the background when it is not loaded yet. */
    fun prefetch()

    /** TMDB ids of MyAnimeList entry [malId], waiting at most [waitMillis] for the table; null when unknown. */
    suspend fun tmdbIdsForMal(malId: String, waitMillis: Long): AnimeTmdbIds?
}

/** An [AnimeIdMappings] that knows nothing. */
object NoAnimeIdMappings : AnimeIdMappings {
    override fun prefetch() = Unit
    override suspend fun tmdbIdsForMal(malId: String, waitMillis: Long): AnimeTmdbIds? = null
}

/**
 * The anibridge-mappings dataset (MIT, github.com/anibridge/anibridge-mappings), reduced to what the player
 * sources need: MyAnimeList id to TMDB ids. The published file weighs about 10 MB; it is read as a stream,
 * only the MyAnimeList entries pointing at TMDB are kept (about 10,000 lines), and that small table is
 * cached for a week. One download at a time; after a failure, no new attempt for [RETRY_AFTER_MILLIS].
 */
class AnibridgeMappings internal constructor(
    private val client: OkHttpClient,
    private val cache: ProviderCache,
    private val url: String,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) : AnimeIdMappings {

    constructor(context: ProviderContext) : this(
        client = context.httpClient,
        cache = context.cache,
        url = DEFAULT_URL,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val lock = Any()
    private var table: Map<String, AnimeTmdbIds>? = null
    private var loadedAt = 0L
    private var loading: Deferred<Map<String, AnimeTmdbIds>?>? = null
    private var failedAt: Long? = null

    override fun prefetch() {
        load()
    }

    override suspend fun tmdbIdsForMal(malId: String, waitMillis: Long): AnimeTmdbIds? {
        if (malId.isEmpty() || !malId.all(Char::isDigit)) return null
        return withTimeoutOrNull(waitMillis) { load().await() }?.get(malId)
    }

    private fun load(): Deferred<Map<String, AnimeTmdbIds>?> = synchronized(lock) {
        val now = clock()
        table?.takeIf { now - loadedAt < TABLE_TTL }?.let { return CompletableDeferred(it) }
        loading?.takeIf { it.isActive }?.let { return it }
        failedAt?.takeIf { now - it < RETRY_AFTER_MILLIS }?.let { return CompletableDeferred(table) }
        scope.async {
            val loaded = try {
                readCached() ?: download()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            synchronized(lock) {
                if (loaded != null) {
                    table = loaded
                    loadedAt = clock()
                    failedAt = null
                } else {
                    failedAt = clock()
                }
                // A failed refresh keeps serving the table loaded before.
                table
            }
        }.also { loading = it }
    }

    private suspend fun readCached(): Map<String, AnimeTmdbIds>? =
        cache.get(CACHE_KEY)?.let(::decode)?.takeIf { it.isNotEmpty() }

    private suspend fun download(): Map<String, AnimeTmdbIds>? {
        val parsed = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                parse(body.charStream())
            }
        }?.takeIf { it.isNotEmpty() } ?: return null
        cache.put(CACHE_KEY, encode(parsed), TABLE_TTL)
        return parsed
    }

    companion object {
        const val DEFAULT_URL = "https://github.com/anibridge/anibridge-mappings/releases/download/v3/mappings.min.json"
        const val USER_AGENT = "DarkFlixTV (https://github.com/Darkainz/DarkFlix-TV)"
        const val TABLE_TTL = 7L * 24 * 3_600_000
        const val RETRY_AFTER_MILLIS = 30 * 60_000L
        internal const val CACHE_KEY = "anibridge:v2:mal-tmdb"

        /**
         * Reads the dataset as a stream and keeps, for each `mal:<id>` entry, its TMDB movie and where its
         * episodes are in a TMDB show's seasons ([select]).
         */
        internal fun parse(reader: Reader): Map<String, AnimeTmdbIds> {
            val scanner = JsonScanner(if (reader is BufferedReader) reader else BufferedReader(reader, 64 * 1024))
            val table = HashMap<String, AnimeTmdbIds>()
            scanner.forEachMember { key ->
                val malId = key.removePrefix("mal:").takeIf { key.startsWith("mal:") && it.isNotEmpty() && it.all(Char::isDigit) }
                if (malId == null) {
                    scanner.skipValue()
                    return@forEachMember
                }
                val targets = mutableListOf<Pair<String, List<Pair<String, String>>>>()
                scanner.forEachMember { target ->
                    if (target.startsWith("tmdb_")) {
                        val ranges = mutableListOf<Pair<String, String>>()
                        scanner.forEachMember { source ->
                            if (scanner.peekIsString()) ranges += source to scanner.readString() else scanner.skipValue()
                        }
                        targets += target to ranges
                    } else {
                        scanner.skipValue()
                    }
                }
                select(targets)?.let { table[malId] = it }
            }
            return table
        }

        /**
         * The entry's film, and its show with every episode range of it. Ranges that split or merge episodes
         * (several segments, a ratio, lengths that differ) are dropped; ranges that claim the same episode
         * twice (two numberings of one show) make the show mapping ambiguous, and it is dropped whole.
         */
        internal fun select(targets: List<Pair<String, List<Pair<String, String>>>>): AnimeTmdbIds? {
            val movieId = targets.firstNotNullOfOrNull { (target, _) ->
                target.split(':').takeIf { it.size == 2 && it[0] == "tmdb_movie" }?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
            }
            val byShow = LinkedHashMap<Long, MutableList<TmdbEpisodeRange>>()
            for ((target, ranges) in targets) {
                val parts = target.split(':')
                if (parts.size != 3 || parts[0] != "tmdb_show") continue
                val id = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: continue
                val season = parts[2].takeIf { it.startsWith("s") }?.drop(1)?.toIntOrNull()?.takeIf { it > 0 } ?: continue
                val list = byShow.getOrPut(id) { mutableListOf() }
                ranges.mapNotNullTo(list) { (source, episodes) -> range(source, episodes, season) }
            }
            // Several shows for one entry: keep the one holding its first episode.
            val show = byShow.filterValues { it.isNotEmpty() }.minByOrNull { (_, ranges) -> ranges.minOf { it.firstEpisode } }
            val ranges = show?.value?.sortedBy { it.firstEpisode }?.takeIf(::disjoint).orEmpty()
            val showId = show?.key?.takeIf { ranges.isNotEmpty() }
            if (movieId == null && showId == null) return null
            return AnimeTmdbIds(movieId, showId, ranges)
        }

        /** Source episodes "x-y" ("x-" open, "x" one) to TMDB episodes of [season], when it is a plain shift. */
        private fun range(source: String, target: String, season: Int): TmdbEpisodeRange? {
            if (',' in target || '|' in target) return null
            val first = rangeStart(source) ?: return null
            val targetFirst = rangeStart(target) ?: return null
            val length = rangeLength(source)
            if (length == INVALID_RANGE || length != rangeLength(target)) return null
            return TmdbEpisodeRange(
                firstEpisode = first,
                lastEpisode = length?.let { first + it - 1 },
                tmdbSeason = season,
                episodeOffset = targetFirst - first,
            )
        }

        /** True when no two of [sorted] (by first episode) claim the same episode. */
        private fun disjoint(sorted: List<TmdbEpisodeRange>): Boolean =
            sorted.zipWithNext().all { (a, b) -> a.lastEpisode != null && a.lastEpisode < b.firstEpisode }

        private const val INVALID_RANGE = -1

        private fun rangeStart(range: String): Int? = range.substringBefore('-').trim().toIntOrNull()?.takeIf { it > 0 }

        /** Number of episodes of "x-y", null for an open range "x-" (same meaning on both sides), 1 for "x". */
        private fun rangeLength(range: String): Int? {
            if ('-' !in range) return 1
            val end = range.substringAfter('-').trim()
            if (end.isEmpty()) return null
            val start = rangeStart(range) ?: return INVALID_RANGE
            val last = end.toIntOrNull()?.takeIf { it >= start } ?: return INVALID_RANGE
            return last - start + 1
        }

        /** One line per entry: "mal,movie,show,first-last:season:offset;..." (an open range has no last). */
        internal fun encode(table: Map<String, AnimeTmdbIds>): String = buildString {
            for ((mal, ids) in table) {
                append(mal).append(',')
                append(ids.movieId ?: "").append(',')
                append(ids.showId ?: "").append(',')
                ids.episodeRanges.joinTo(this, ";") { r ->
                    "${r.firstEpisode}-${r.lastEpisode ?: ""}:${r.tmdbSeason}:${r.episodeOffset}"
                }
                append('\n')
            }
        }

        internal fun decode(text: String): Map<String, AnimeTmdbIds> {
            val table = HashMap<String, AnimeTmdbIds>()
            text.lineSequence().forEach { line ->
                val fields = line.split(',')
                if (fields.size != 4 || fields[0].isEmpty()) return@forEach
                val ranges = fields[3].split(';').filter(String::isNotEmpty).mapNotNull { item ->
                    val (span, season, offset) = item.split(':').takeIf { it.size == 3 } ?: return@mapNotNull null
                    TmdbEpisodeRange(
                        firstEpisode = span.substringBefore('-').toIntOrNull() ?: return@mapNotNull null,
                        lastEpisode = span.substringAfter('-', "").toIntOrNull(),
                        tmdbSeason = season.toIntOrNull() ?: return@mapNotNull null,
                        episodeOffset = offset.toIntOrNull() ?: return@mapNotNull null,
                    )
                }
                table[fields[0]] = AnimeTmdbIds(fields[1].toLongOrNull(), fields[2].toLongOrNull(), ranges)
            }
            return table
        }
    }
}

/** Just enough of a streaming JSON reader to walk a large object without building it in memory. */
internal class JsonScanner(private val reader: Reader) {
    private var peeked = NONE

    private fun peek(): Int {
        if (peeked == NONE) peeked = reader.read()
        return peeked
    }

    private fun next(): Int = peek().also { peeked = NONE }

    private fun skipWhitespace() {
        while (true) {
            when (peek()) {
                ' '.code, '\n'.code, '\r'.code, '\t'.code -> next()
                else -> return
            }
        }
    }

    private fun expect(char: Char) {
        skipWhitespace()
        val read = next()
        if (read != char.code) throw IOException("Expected '$char' but read ${if (read < 0) "end of input" else "'${read.toChar()}'"}")
    }

    fun peekIsString(): Boolean {
        skipWhitespace()
        return peek() == '"'.code
    }

    fun readString(): String {
        expect('"')
        val text = StringBuilder()
        while (true) {
            when (val c = next()) {
                -1 -> throw IOException("Unterminated string")
                '"'.code -> return text.toString()
                '\\'.code -> when (val escaped = next()) {
                    'n'.code -> text.append('\n')
                    't'.code -> text.append('\t')
                    'r'.code -> text.append('\r')
                    'b'.code -> text.append('\b')
                    'f'.code -> text.append('\u000C')
                    'u'.code -> {
                        val hex = CharArray(4) { next().takeIf { it >= 0 }?.toChar() ?: throw IOException("Bad escape") }
                        text.append(String(hex).toIntOrNull(16)?.toChar() ?: throw IOException("Bad escape"))
                    }
                    -1 -> throw IOException("Unterminated string")
                    else -> text.append(escaped.toChar())
                }
                else -> text.append(c.toChar())
            }
        }
    }

    /** Calls [onMember] with each key of the next object; [onMember] must read or skip the value. */
    fun forEachMember(onMember: (String) -> Unit) {
        expect('{')
        skipWhitespace()
        if (peek() == '}'.code) {
            next()
            return
        }
        while (true) {
            val key = readString()
            expect(':')
            onMember(key)
            skipWhitespace()
            when (next()) {
                ','.code -> continue
                '}'.code -> return
                else -> throw IOException("Expected ',' or '}'")
            }
        }
    }

    /** Skips the next value, whatever it is. */
    fun skipValue() {
        skipWhitespace()
        when (peek()) {
            '"'.code -> readString()
            '{'.code, '['.code -> {
                var depth = 0
                do {
                    when (peek()) {
                        -1 -> throw IOException("Unterminated value")
                        '"'.code -> {
                            readString()
                            continue
                        }
                        '{'.code, '['.code -> depth++
                        '}'.code, ']'.code -> depth--
                    }
                    next()
                } while (depth > 0)
            }
            else -> while (true) {
                when (peek()) {
                    -1, ','.code, '}'.code, ']'.code, ' '.code, '\n'.code, '\r'.code, '\t'.code -> return
                    else -> next()
                }
            }
        }
    }

    private companion object {
        const val NONE = -2
    }
}
