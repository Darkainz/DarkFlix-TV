package com.darkflix.tv.providers.wikidata

import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** French titles of films and series, looked up by IMDb id. */
interface FrenchTitleSource {
    /**
     * The French titles known for [imdbIds]; an id without one is absent from the map. Waits at most
     * [waitMillis]: lookups still running then go on in the background and fill the cache for next time.
     */
    suspend fun frenchTitles(imdbIds: Collection<String>, waitMillis: Long): Map<String, String>
}

/** A [FrenchTitleSource] that knows no French title. */
object NoFrenchTitles : FrenchTitleSource {
    override suspend fun frenchTitles(imdbIds: Collection<String>, waitMillis: Long): Map<String, String> = emptyMap()
}

/**
 * French labels from Wikidata (CC0), by IMDb id (property P345), asked in batches through the public SPARQL
 * endpoint. Every answer is cached per id, a missing label too, so a title is asked for at most once a month.
 * An id already being looked up is not asked again: callers share the running lookup. At most
 * [maxParallelBatches] batches run at once, as the endpoint asks.
 */
class WikidataFrenchTitles internal constructor(
    private val client: OkHttpClient,
    private val cache: ProviderCache,
    private val endpoint: String,
    private val scope: CoroutineScope,
    private val batchSize: Int = BATCH_SIZE,
    maxParallelBatches: Int = MAX_PARALLEL_BATCHES,
) : FrenchTitleSource {

    constructor(context: ProviderContext) : this(
        client = context.httpClient,
        cache = context.cache,
        endpoint = DEFAULT_ENDPOINT,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    private val permits = Semaphore(maxParallelBatches)
    private val inFlight = ConcurrentHashMap<String, Deferred<String?>>()
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun frenchTitles(imdbIds: Collection<String>, waitMillis: Long): Map<String, String> {
        val ids = imdbIds.filter(::isImdbId).distinct()
        if (ids.isEmpty()) return emptyMap()
        val found = LinkedHashMap<String, String>()
        val missing = mutableListOf<String>()
        for (id in ids) {
            when (val cached = cache.get(cacheKey(id))) {
                null -> missing += id
                NO_TITLE -> Unit
                else -> found[id] = cached
            }
        }
        if (missing.isEmpty()) return found
        val pending = lookUp(missing)
        withTimeoutOrNull(waitMillis) {
            for ((id, lookup) in pending) lookup.await()?.let { found[id] = it }
        }
        return found
    }

    /** One shared lookup per id: ids already in flight join it, the others are fetched in batches. */
    private fun lookUp(ids: List<String>): Map<String, Deferred<String?>> {
        val lookups = LinkedHashMap<String, Deferred<String?>>()
        val toFetch = mutableListOf<Pair<String, CompletableDeferred<String?>>>()
        for (id in ids) {
            val fresh = CompletableDeferred<String?>()
            val running = inFlight.putIfAbsent(id, fresh)
            if (running != null) {
                lookups[id] = running
            } else {
                lookups[id] = fresh
                toFetch += id to fresh
            }
        }
        toFetch.chunked(batchSize).forEach { batch ->
            // ATOMIC: the batch always runs its finally block, so no caller waits on a lookup that never ends.
            scope.launch(start = CoroutineStart.ATOMIC) {
                try {
                    val titles = permits.withPermit { fetch(batch.map { it.first }) }
                    for ((id, lookup) in batch) {
                        val title = titles?.get(id)
                        // A failed request caches nothing: the next screen asks again.
                        if (titles != null) {
                            cache.put(cacheKey(id), title ?: NO_TITLE, if (title != null) TITLE_TTL else NO_TITLE_TTL)
                        }
                        lookup.complete(title)
                    }
                } finally {
                    for ((id, lookup) in batch) {
                        lookup.complete(null)
                        inFlight.remove(id, lookup)
                    }
                }
            }
        }
        return lookups
    }

    /** French labels of [ids], or null when the request failed (network, HTTP error, unreadable answer). */
    private suspend fun fetch(ids: List<String>): Map<String, String>? = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(endpoint)
            .post(FormBody.Builder().add("query", query(ids)).build())
            .header("Accept", "application/sparql-results+json")
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                parseLabels(json, response.body?.string().orEmpty())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    companion object {
        const val DEFAULT_ENDPOINT = "https://query.wikidata.org/sparql"
        /** Wikidata asks automated clients for a descriptive User-Agent that names the project. */
        const val USER_AGENT = "DarkFlixTV (https://github.com/Darkainz/DarkFlix-TV)"
        const val BATCH_SIZE = 50
        const val MAX_PARALLEL_BATCHES = 2
        const val TITLE_TTL = 30L * 24 * 3_600_000
        const val NO_TITLE_TTL = 7L * 24 * 3_600_000
        /** Cached for an id Wikidata has no French label for; never a real title (it has a colon and no space). */
        private const val NO_TITLE = "wikidata:none"
        private val IMDB_ID = Regex("""tt\d{1,10}""")

        fun isImdbId(value: String): Boolean = IMDB_ID.matches(value)

        internal fun cacheKey(imdbId: String) = "wikidata:fr-title:v1:$imdbId"

        /** SPARQL query for the French labels of [ids]; ids are validated, so nothing else reaches the query. */
        internal fun query(ids: List<String>): String {
            val values = ids.filter(::isImdbId).joinToString(" ") { "\"$it\"" }
            return "SELECT ?imdb ?label WHERE { VALUES ?imdb { $values } ?item wdt:P345 ?imdb . " +
                "?item rdfs:label ?label . FILTER(LANG(?label) = \"fr\") }"
        }

        /** IMDb id to French label from a SPARQL JSON answer; the first label wins when an id has several. */
        internal fun parseLabels(json: Json, body: String): Map<String, String>? {
            val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject ?: return null
            val bindings = (root["results"] as? JsonObject)?.get("bindings") as? JsonArray ?: return null
            val labels = LinkedHashMap<String, String>()
            for (binding in bindings) {
                val row = binding as? JsonObject ?: continue
                val imdb = row.value("imdb")?.takeIf(::isImdbId) ?: continue
                val label = row.value("label")?.trim()?.takeIf(String::isNotEmpty) ?: continue
                if (imdb !in labels) labels[imdb] = label
            }
            return labels
        }

        private fun JsonObject.value(name: String): String? =
            ((this[name] as? JsonObject)?.get("value") as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
