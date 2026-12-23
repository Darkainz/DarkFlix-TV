package com.darkflix.tv.providers.anibridge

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
 * TMDB ids of one MyAnimeList entry. An anime catalogue lists each season (or cour) as its own title, so a
 * series maps to one season of a TMDB show, possibly with shifted episode numbers.
 */
data class AnimeTmdbIds(
    val movieId: Long? = null,
    val showId: Long? = null,
    val showSeason: Int? = null,
    /** Added to the entry's episode number to get the TMDB episode number. */
    val episodeOffset: Int = 0,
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
        internal const val CACHE_KEY = "anibridge:v1:mal-tmdb"

        /**
         * Reads the dataset as a stream and keeps, for each `mal:<id>` entry, its TMDB movie and the TMDB show
         * season its first episode falls in. A show season is kept only when every episode range of the
         * entry shifts by the same amount, so an episode never lands on the wrong TMDB episode.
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

        internal fun select(targets: List<Pair<String, List<Pair<String, String>>>>): AnimeTmdbIds? {
            val movieId = targets.firstNotNullOfOrNull { (target, _) ->
                target.split(':').takeIf { it.size == 2 && it[0] == "tmdb_movie" }?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
            }
            val show = targets.mapNotNull { (target, ranges) ->
                val parts = target.split(':')
                if (parts.size != 3 || parts[0] != "tmdb_show") return@mapNotNull null
                val id = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return@mapNotNull null
                val season = parts[2].removePrefix("s").takeIf { parts[2].startsWith("s") }?.toIntOrNull()
                    ?.takeIf { it > 0 } ?: return@mapNotNull null
                val shift = consistentShift(ranges) ?: return@mapNotNull null
                ShowCandidate(id, season, shift.first, shift.second)
            }.minWithOrNull(compareBy<ShowCandidate> { it.firstSourceEpisode }.thenBy { it.season })
            if (movieId == null && show == null) return null
            return AnimeTmdbIds(movieId, show?.id, show?.season, show?.offset ?: 0)
        }

        private data class ShowCandidate(val id: Long, val season: Int, val firstSourceEpisode: Int, val offset: Int)

        /** (first source episode, shift) when every range shifts episodes by the same amount, else null. */
        private fun consistentShift(ranges: List<Pair<String, String>>): Pair<Int, Int>? {
            if (ranges.isEmpty()) return null
            var shift: Int? = null
            var first = Int.MAX_VALUE
            for ((source, target) in ranges) {
                // Several target segments or a ratio mean episodes are split or merged: no simple shift.
                if (',' in target || '|' in target) return null
                val sourceStart = rangeStart(source) ?: return null
                val targetStart = rangeStart(target) ?: return null
                val length = rangeLength(source)
                if (length == INVALID_RANGE || length != rangeLength(target)) return null
                val delta = targetStart - sourceStart
                if (shift != null && shift != delta) return null
                shift = delta
                first = minOf(first, sourceStart)
            }
            return shift?.let { first to it }
        }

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

        internal fun encode(table: Map<String, AnimeTmdbIds>): String = buildString {
            for ((mal, ids) in table) {
                append(mal).append(',')
                append(ids.movieId ?: "").append(',')
                append(ids.showId ?: "").append(',')
                append(ids.showSeason ?: "").append(',')
                append(ids.episodeOffset).append('\n')
            }
        }

        internal fun decode(text: String): Map<String, AnimeTmdbIds> {
            val table = HashMap<String, AnimeTmdbIds>()
            text.lineSequence().forEach { line ->
                val fields = line.split(',')
                if (fields.size != 5 || fields[0].isEmpty()) return@forEach
                table[fields[0]] = AnimeTmdbIds(
                    movieId = fields[1].toLongOrNull(),
                    showId = fields[2].toLongOrNull(),
                    showSeason = fields[3].toIntOrNull(),
                    episodeOffset = fields[4].toIntOrNull() ?: 0,
                )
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
