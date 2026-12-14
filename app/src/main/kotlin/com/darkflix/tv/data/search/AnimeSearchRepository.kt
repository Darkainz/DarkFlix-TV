package com.darkflix.tv.data.search

import com.darkflix.tv.data.catalog.AnimeSamaCatalogSearchSource
import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.catalog.expandAnimeSearchAlias
import com.darkflix.tv.data.metadata.KitsuMetadata
import com.darkflix.tv.data.metadata.MetadataProvider
import com.darkflix.tv.data.metadata.normalizeAnimeTitle
import com.darkflix.tv.data.metadata.rankKitsuMetadata
import com.darkflix.tv.data.metadata.scoreAnimeTitle
import com.darkflix.tv.domain.model.ExternalIds
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

interface AnimeSearchCache {
    suspend fun get(key: String, now: Long): String?
    suspend fun put(key: String, payload: String, expiresAt: Long)
    suspend fun remove(key: String)
}

enum class AnimeCatalogAvailability {
    VERIFYING,
    AVAILABLE,
    NO_EPISODES,
    NOT_FOUND,
    NOT_VERIFIED,
    CHECK_FAILED,
}

enum class AnimeSearchPhase {
    IDLE,
    SEARCHING_KITSU,
    VERIFYING_ANIME_SAMA,
    COMPLETE,
    ERROR,
}

data class AnimeSearchCandidate(
    val anime: Media,
    val availability: AnimeCatalogAvailability,
    val matchScore: Int,
    val catalogEntry: AnimeSamaSearchEntry? = null,
)

data class AnimeSearchState(
    val phase: AnimeSearchPhase,
    val candidates: List<AnimeSearchCandidate> = emptyList(),
    val message: String? = null,
)

class AnimeSearchRepository(
    private val metadataProvider: MetadataProvider,
    private val catalogProvider: AnimeSamaCatalogSearchSource,
    private val cache: AnimeSearchCache,
    private val nowMillis: () -> Long = System::currentTimeMillis,
) {
    private val json = Json {
        ignoreUnknownKeys = true
    }
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<AnimeSearchState>>()

    fun search(query: String): Flow<AnimeSearchState> = flow {
        val trimmedQuery = query.trim()
        if (trimmedQuery.length < 2) {
            emit(AnimeSearchState(AnimeSearchPhase.IDLE))
            return@flow
        }

        val canonicalQuery = expandAnimeSearchAlias(trimmedQuery)
        val requestKey = normalizeAnimeTitle(canonicalQuery)
        val completion = CompletableDeferred<AnimeSearchState>()
        val existing = inFlight.putIfAbsent(requestKey, completion)
        if (existing != null) {
            emit(AnimeSearchState(AnimeSearchPhase.SEARCHING_KITSU))
            try {
                emit(existing.await())
            } catch (cancelled: CancellationException) {
                currentCoroutineContext().ensureActive()
                emitAll(search(trimmedQuery))
            }
            return@flow
        }

        try {
            searchOnce(trimmedQuery, canonicalQuery).collect { state ->
                if (state.phase == AnimeSearchPhase.COMPLETE || state.phase == AnimeSearchPhase.ERROR) {
                    completion.complete(state)
                }
                emit(state)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } finally {
            inFlight.remove(requestKey, completion)
            if (!completion.isCompleted) {
                completion.completeExceptionally(CancellationException("Anime search was cancelled."))
            }
        }
    }

    private fun searchOnce(
        userQuery: String,
        canonicalQuery: String,
    ): Flow<AnimeSearchState> = flow {
        emit(AnimeSearchState(AnimeSearchPhase.SEARCHING_KITSU, message = "Recherche des titres sur Kitsu…"))

        val kitsuResults = try {
            loadKitsuResults(canonicalQuery)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.ERROR,
                    message = "Kitsu est indisponible. Vérifie la connexion puis réessaie.",
                ),
            )
            return@flow
        } catch (_: SerializationException) {
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.ERROR,
                    message = "Kitsu est indisponible. Vérifie la connexion puis réessaie.",
                ),
            )
            return@flow
        }

        var matches = rankKitsuMetadata(canonicalQuery, kitsuResults)
        if (matches.isEmpty() && normalizeAnimeTitle(userQuery) != normalizeAnimeTitle(canonicalQuery)) {
            matches = try {
                rankKitsuMetadata(userQuery, loadKitsuResults(userQuery))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                emit(
                    AnimeSearchState(
                        phase = AnimeSearchPhase.ERROR,
                        message = "Kitsu est indisponible. Vérifie la connexion puis réessaie.",
                    ),
                )
                return@flow
            } catch (_: SerializationException) {
                emit(
                    AnimeSearchState(
                        phase = AnimeSearchPhase.ERROR,
                        message = "Kitsu est indisponible. Vérifie la connexion puis réessaie.",
                    ),
                )
                return@flow
            }
        }
        matches = matches.take(MAX_KITSU_CANDIDATES)
        if (matches.isEmpty()) {
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    message = "Aucun titre correspondant trouvé sur Kitsu.",
                ),
            )
            return@flow
        }

        val candidateStates = LinkedHashMap<String, AnimeSearchCandidate>()
        matches.forEach { match ->
            candidateStates[match.metadata.kitsuId] = match.toCandidate(
                availability = AnimeCatalogAvailability.VERIFYING,
            )
        }
        emit(
            AnimeSearchState(
                phase = AnimeSearchPhase.VERIFYING_ANIME_SAMA,
                candidates = candidateStates.values.toList(),
                message = "Titres identifiés sur Kitsu; vérification du catalogue Anime-Sama…",
            ),
        )

        val pendingMatches = mutableListOf<com.darkflix.tv.data.metadata.KitsuTitleMatch>()
        for (match in matches) {
            val mapping = readMapping(match.metadata.kitsuId)
            if (mapping == null) {
                pendingMatches += match
            } else {
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = mapping.availability,
                    entry = mapping.entry,
                )
            }
        }

        if (pendingMatches.isEmpty()) {
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    candidates = candidateStates.values.distinctBy { it.catalogEntry?.slug ?: it.anime.id },
                ),
            )
            return@flow
        }

        emit(
            AnimeSearchState(
                phase = AnimeSearchPhase.VERIFYING_ANIME_SAMA,
                candidates = candidateStates.values.toList(),
                message = "Vérification des correspondances Anime-Sama…",
            ),
        )

        val catalogQuery = preferredCatalogQuery(userQuery, canonicalQuery, pendingMatches.first().metadata)
        val searchCacheKey = "anime-sama:no-results:v1:${normalizeAnimeTitle(catalogQuery)}"
        val noResultsCached = cache.get(searchCacheKey, nowMillis()) != null
        val catalogEntries = try {
            if (noResultsCached) emptyList() else catalogProvider.search(catalogQuery)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            val failed = candidateStates.mapValues { (_, candidate) ->
                if (candidate.availability == AnimeCatalogAvailability.VERIFYING) {
                    candidate.copy(availability = AnimeCatalogAvailability.CHECK_FAILED)
                } else {
                    candidate
                }
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.ERROR,
                    candidates = failed.values.toList(),
                    message = "La vérification Anime-Sama a échoué. Réessaie dans un instant.",
                ),
            )
            return@flow
        } catch (_: SerializationException) {
            val failed = candidateStates.mapValues { (_, candidate) ->
                if (candidate.availability == AnimeCatalogAvailability.VERIFYING) {
                    candidate.copy(availability = AnimeCatalogAvailability.CHECK_FAILED)
                } else {
                    candidate
                }
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.ERROR,
                    candidates = failed.values.toList(),
                    message = "La vérification Anime-Sama a échoué. Réessaie dans un instant.",
                ),
            )
            return@flow
        }

        if (catalogEntries.isEmpty()) {
            if (!noResultsCached) {
                cache.put(
                    key = searchCacheKey,
                    payload = "checked",
                    expiresAt = nowMillis() + NEGATIVE_CATALOG_CACHE_TTL_MS,
                )
            }
            pendingMatches.forEach { match ->
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = AnimeCatalogAvailability.NOT_FOUND,
                )
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    candidates = candidateStates.values.toList(),
                    message = "Kitsu a reconnu ces titres, mais Anime-Sama ne les a pas trouvés.",
                ),
            )
            return@flow
        }

        val rankedEntries = catalogEntries.mapNotNull { entry ->
            val bestMatch = pendingMatches.maxWithOrNull(
                compareBy<com.darkflix.tv.data.metadata.KitsuTitleMatch> {
                    bestTitleScore(entry.title, it.metadata)
                }.thenBy { it.score }
                    // An Anime-Sama entry is a franchise page: on a tie, the TV series and then the
                    // original (oldest) work own it, not a film or special of the same franchise.
                    .thenBy { franchiseRank(it.metadata.subtype) }
                    .thenByDescending { it.metadata.releaseYear ?: Int.MAX_VALUE },
            ) ?: return@mapNotNull null
            val score = bestTitleScore(entry.title, bestMatch.metadata)
            if (score < MIN_CATALOG_MATCH_SCORE) null else RankedCatalogEntry(entry, bestMatch, score)
        }.distinctBy { it.entry.slug }
            .sortedWith(
                compareByDescending<RankedCatalogEntry> { it.score }
                    .thenByDescending { it.kitsuMatch.score },
            )

        val entriesToVerify = rankedEntries.take(MAX_CATALOG_VERIFICATIONS)
        if (entriesToVerify.isEmpty()) {
            pendingMatches.forEach { match ->
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = AnimeCatalogAvailability.NOT_VERIFIED,
                )
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    candidates = candidateStates.values.toList(),
                    message = "Kitsu a identifié des titres, mais aucun résultat Anime-Sama ne correspond assez sûrement.",
                ),
            )
            return@flow
        }

        for (rankedEntry in entriesToVerify) {
            val details = try {
                catalogProvider.getDetails(rankedEntry.entry)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (notFound: AnimeSamaHttpException) {
                val match = rankedEntry.kitsuMatch
                if (notFound.statusCode == 404) {
                    candidateStates[match.metadata.kitsuId] = match.toCandidate(
                        availability = AnimeCatalogAvailability.NOT_FOUND,
                    )
                    writeMapping(match.metadata, AnimeCatalogAvailability.NOT_FOUND, null)
                } else {
                    candidateStates[match.metadata.kitsuId] = match.toCandidate(
                        availability = AnimeCatalogAvailability.CHECK_FAILED,
                    )
                    emit(
                        AnimeSearchState(
                            phase = AnimeSearchPhase.ERROR,
                            candidates = candidateStates.values.toList(),
                            message = "La fiche Anime-Sama n’a pas pu être vérifiée.",
                        ),
                    )
                    return@flow
                }
                continue
            } catch (_: IOException) {
                val match = rankedEntry.kitsuMatch
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = AnimeCatalogAvailability.CHECK_FAILED,
                )
                emit(
                    AnimeSearchState(
                        phase = AnimeSearchPhase.ERROR,
                        candidates = candidateStates.values.toList(),
                        message = "La vérification Anime-Sama a échoué. Réessaie dans un instant.",
                    ),
                )
                return@flow
            }
            val match = rankedEntry.kitsuMatch
            val availability = when {
                details == null -> AnimeCatalogAvailability.NOT_FOUND
                details.hasCatalogEpisodes -> AnimeCatalogAvailability.AVAILABLE
                else -> AnimeCatalogAvailability.NO_EPISODES
            }
            val confirmedEntry = rankedEntry.entry.takeIf { details != null }
            candidateStates[match.metadata.kitsuId] = match.toCandidate(availability, confirmedEntry)
            writeMapping(match.metadata, availability, confirmedEntry)
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.VERIFYING_ANIME_SAMA,
                    candidates = candidateStates.values.toList(),
                    message = "Vérification Anime-Sama en cours…",
                ),
            )
        }

        val unmatchedCandidates = pendingMatches.filter { match ->
            candidateStates[match.metadata.kitsuId]?.availability == AnimeCatalogAvailability.VERIFYING
        }
        unmatchedCandidates.forEach { match ->
            candidateStates[match.metadata.kitsuId] = match.toCandidate(
                availability = AnimeCatalogAvailability.NOT_VERIFIED,
            )
        }
        emit(
            AnimeSearchState(
                phase = AnimeSearchPhase.COMPLETE,
                candidates = candidateStates.values.distinctBy { it.catalogEntry?.slug ?: it.anime.id },
                message = "Vérification du catalogue terminée.",
            ),
        )
    }

    private suspend fun loadKitsuResults(query: String): List<KitsuMetadata> {
        val key = "kitsu-search:v1:${normalizeAnimeTitle(query)}"
        val cached = cache.get(key, nowMillis())
        if (cached != null) {
            return try {
                json.decodeFromString<List<KitsuMetadata>>(cached)
            } catch (invalidCache: SerializationException) {
                cache.remove(key)
                metadataProvider.searchAll(query).also { saveKitsuResults(key, it) }
            }
        }
        return metadataProvider.searchAll(query).also { saveKitsuResults(key, it) }
    }

    private suspend fun saveKitsuResults(key: String, results: List<KitsuMetadata>) {
        val ttl = if (results.isEmpty()) EMPTY_KITSU_CACHE_TTL_MS else KITSU_CACHE_TTL_MS
        cache.put(
            key = key,
            payload = json.encodeToString(results),
            expiresAt = nowMillis() + ttl,
        )
    }

    private suspend fun readMapping(kitsuId: String): CachedAnimeSamaMapping? {
        val key = mappingKey(kitsuId)
        val payload = cache.get(key, nowMillis()) ?: return null
        return try {
            json.decodeFromString<CachedAnimeSamaMapping>(payload)
        } catch (invalidCache: SerializationException) {
            cache.remove(key)
            null
        }
    }

    private suspend fun writeMapping(
        metadata: KitsuMetadata,
        availability: AnimeCatalogAvailability,
        entry: AnimeSamaSearchEntry?,
    ) {
        val ttl = if (availability == AnimeCatalogAvailability.AVAILABLE) {
            AVAILABLE_MAPPING_TTL_MS
        } else {
            NEGATIVE_MAPPING_TTL_MS
        }
        val mapping = CachedAnimeSamaMapping(
            kitsuId = metadata.kitsuId,
            canonicalTitle = metadata.title,
            alternativeTitles = metadata.alternativeTitles,
            entry = entry,
            availability = availability,
            verifiedAt = nowMillis(),
        )
        cache.put(
            key = mappingKey(metadata.kitsuId),
            payload = json.encodeToString(mapping),
            expiresAt = nowMillis() + ttl,
        )
    }

    private fun preferredCatalogQuery(
        userQuery: String,
        canonicalQuery: String,
        metadata: KitsuMetadata,
    ): String {
        if (normalizeAnimeTitle(userQuery) != normalizeAnimeTitle(canonicalQuery)) return canonicalQuery
        return (listOf(metadata.title) + metadata.alternativeTitles)
            .firstOrNull { scoreAnimeTitle(userQuery, it) == 100 }
            ?: metadata.title
    }

    private fun bestTitleScore(title: String, metadata: KitsuMetadata): Int =
        (listOf(metadata.title) + metadata.alternativeTitles)
            .maxOfOrNull { scoreAnimeTitle(title, it) }
            ?: 0

    private fun com.darkflix.tv.data.metadata.KitsuTitleMatch.toCandidate(
        availability: AnimeCatalogAvailability,
        entry: AnimeSamaSearchEntry? = null,
    ): AnimeSearchCandidate {
        val metadata = this.metadata
        val id = entry?.let { "as:${it.slug}" } ?: "kitsu:${metadata.kitsuId}"
        val anime = Media(
            id = id,
            title = metadata.title,
            alternativeTitles = metadata.alternativeTitles,
            synopsis = metadata.synopsis.orEmpty(),
            genres = metadata.genres,
            type = MediaType.ANIME,
            releaseYear = metadata.releaseYear,
            seasons = emptyList(),
            posterUrl = metadata.posterUrl ?: entry?.posterUrl,
            externalIds = ExternalIds(kitsuId = metadata.kitsuId),
            sources = listOfNotNull(
                entry?.let { ProviderRef(providerId = ANIME_SAMA_PROVIDER_ID, itemId = it.slug, locator = it.detailUrl) },
            ),
            catalogPosterUrl = entry?.posterUrl,
        )
        return AnimeSearchCandidate(
            anime = anime,
            availability = availability,
            matchScore = score,
            catalogEntry = entry,
        )
    }

    private data class RankedCatalogEntry(
        val entry: AnimeSamaSearchEntry,
        val kitsuMatch: com.darkflix.tv.data.metadata.KitsuTitleMatch,
        val score: Int,
    )

    @Serializable
    private data class CachedAnimeSamaMapping(
        val kitsuId: String,
        val canonicalTitle: String,
        val alternativeTitles: List<String>,
        val entry: AnimeSamaSearchEntry?,
        val availability: AnimeCatalogAvailability,
        val verifiedAt: Long,
    )

    private fun mappingKey(kitsuId: String) = "anime-sama:mapping:v2:$kitsuId"

    private fun franchiseRank(subtype: String?): Int = when (subtype?.uppercase()) {
        "TV" -> 2
        "ONA", "OVA" -> 1
        else -> 0
    }

    private companion object {
        const val MAX_KITSU_CANDIDATES = 8
        const val MAX_CATALOG_VERIFICATIONS = 3
        const val MIN_CATALOG_MATCH_SCORE = 55
        const val KITSU_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        const val EMPTY_KITSU_CACHE_TTL_MS = 2L * 60L * 1000L
        const val AVAILABLE_MAPPING_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val NEGATIVE_MAPPING_TTL_MS = 6L * 60L * 60L * 1000L
        const val NEGATIVE_CATALOG_CACHE_TTL_MS = 10L * 60L * 1000L
        /** Must match AnimeSamaProvider.info.id. */
        const val ANIME_SAMA_PROVIDER_ID = "anime-sama"
    }
}
