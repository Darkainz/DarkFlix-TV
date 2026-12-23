package com.darkflix.tv.data.search

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import com.darkflix.tv.data.catalog.AnimeSamaCatalogSearchSource
import com.darkflix.tv.data.catalog.AnimeSamaHttpException
import com.darkflix.tv.data.catalog.AnimeSamaDetails
import com.darkflix.tv.data.catalog.AnimeSamaSearchEntry
import com.darkflix.tv.data.catalog.AnimeSamaSlugMatch
import com.darkflix.tv.data.catalog.EmptyResponseException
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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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
import java.util.Locale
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
    /** Set with [AnimeSearchPhase.ERROR] when a call failed, so the caller can report a typed error. */
    val failure: AnimeSearchFailure? = null,
)

private sealed interface SearchAttempt<out T> {
    data class Success<T>(val value: T) : SearchAttempt<T>
    data class Failure(val error: Exception) : SearchAttempt<Nothing>
}

/** Runs [search]; an I/O or decoding failure becomes a value, cancellation always propagates. */
private suspend fun <T> captureSearchAttempt(search: suspend () -> T): SearchAttempt<T> =
    try {
        SearchAttempt.Success(search())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: IOException) {
        SearchAttempt.Failure(error)
    } catch (error: SerializationException) {
        SearchAttempt.Failure(error)
    }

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
        emit(
            AnimeSearchState(
                AnimeSearchPhase.SEARCHING_KITSU,
                message = AppStrings.get(R.string.animesearch_searching),
            ),
        )

        // Kitsu is not rate limited and the site is: asking both at once hides Kitsu's latency.
        val (kitsuAttempt, lookup) = coroutineScope {
            val kitsuSearch = async { captureSearchAttempt { loadKitsuResults(canonicalQuery) } }
            val catalogSearch = async { lookUpCatalog(userQuery) }
            kitsuSearch.await() to catalogSearch.await()
        }
        val directSlugMatch = lookup.directMatch
        if (kitsuAttempt is SearchAttempt.Failure && directSlugMatch == null) {
            val catalogFailed = lookup.attempt as? SearchAttempt.Failure
            emit(
                if (catalogFailed != null) {
                    AnimeSearchState(
                        phase = AnimeSearchPhase.ERROR,
                        message = AppStrings.get(R.string.animesearch_no_answer),
                        failure = catalogFailed.error.toAnimeSamaFailure(),
                    )
                } else {
                    AnimeSearchState(
                        phase = AnimeSearchPhase.ERROR,
                        message = KITSU_UNAVAILABLE,
                        failure = kitsuAttempt.error.toKitsuFailure(),
                    )
                },
            )
            return@flow
        }
        val kitsuResults = (kitsuAttempt as? SearchAttempt.Success)?.value.orEmpty()

        var matches = rankKitsuMetadata(canonicalQuery, kitsuResults)
        if (matches.isEmpty() &&
            directSlugMatch == null &&
            normalizeAnimeTitle(userQuery) != normalizeAnimeTitle(canonicalQuery)
        ) {
            when (val retry = captureSearchAttempt { loadKitsuResults(userQuery) }) {
                is SearchAttempt.Success -> matches = rankKitsuMetadata(userQuery, retry.value)
                is SearchAttempt.Failure -> {
                    emit(
                        AnimeSearchState(
                            phase = AnimeSearchPhase.ERROR,
                            message = KITSU_UNAVAILABLE,
                            failure = retry.error.toKitsuFailure(),
                        ),
                    )
                    return@flow
                }
            }
        }
        matches = matches.take(MAX_KITSU_CANDIDATES)
        if (matches.isEmpty()) {
            if (directSlugMatch != null) {
                emit(directMatchOnlyState(directSlugMatch))
                return@flow
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    message = AppStrings.get(R.string.animesearch_no_match),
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
                message = AppStrings.get(R.string.animesearch_identified),
            ),
        )

        // The page found from its slug is confirmed by the site itself: it is tied to the Kitsu title that
        // resembles it most, and that title is verified again instead of being read from an older mapping.
        val directKitsuId = directSlugMatch?.let { directMatch ->
            matches.maxByOrNull { match -> bestTitleScore(directMatch.entry.title, match.metadata) }
                ?.takeIf { match -> bestTitleScore(directMatch.entry.title, match.metadata) >= MIN_CATALOG_MATCH_SCORE }
                ?.metadata?.kitsuId
        }
        if (directSlugMatch != null && directKitsuId == null) {
            emit(directMatchOnlyState(directSlugMatch))
            return@flow
        }

        val pendingMatches = mutableListOf<com.darkflix.tv.data.metadata.KitsuTitleMatch>()
        for (match in matches) {
            val mapping = if (match.metadata.kitsuId == directKitsuId) {
                null
            } else {
                readMapping(match.metadata.kitsuId)
            }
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
                    candidates = candidateStates.values.distinctBy(::candidateKey),
                ),
            )
            return@flow
        }

        emit(
            AnimeSearchState(
                phase = AnimeSearchPhase.VERIFYING_ANIME_SAMA,
                candidates = candidateStates.values.toList(),
                message = AppStrings.get(R.string.animesearch_checking_matches),
            ),
        )

        var catalogEntries = (lookup.attempt as? SearchAttempt.Success)?.value.orEmpty()
        var catalogError = (lookup.attempt as? SearchAttempt.Failure)?.error
        var rankedEntries = rankCatalogEntries(catalogEntries, pendingMatches)
        if (rankedEntries.isEmpty()) {
            // The site did not know the user's wording: ask again with the title Kitsu resembles most.
            val fallbackQuery = animeSamaSearchQuery(
                preferredCatalogQuery(userQuery, canonicalQuery, pendingMatches.first().metadata),
            )
            if (fallbackQuery.length >= MIN_QUERY_LENGTH &&
                catalogSearchKey(fallbackQuery) != catalogSearchKey(userQuery) &&
                catalogError?.isConnectionFailure() != true
            ) {
                when (val fallback = captureSearchAttempt { loadCatalogResults(fallbackQuery) }) {
                    is SearchAttempt.Success -> {
                        catalogEntries = fallback.value
                        catalogError = null
                        rankedEntries = rankCatalogEntries(catalogEntries, pendingMatches)
                    }
                    is SearchAttempt.Failure -> catalogError = fallback.error
                }
            }
        }
        if (catalogError != null && rankedEntries.isEmpty()) {
            // The site could not be reached: say so instead of claiming the titles do not exist.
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
                    message = AppStrings.get(R.string.animesearch_check_failed),
                    failure = catalogError.toAnimeSamaFailure(),
                ),
            )
            return@flow
        }

        if (rankedEntries.isEmpty()) {
            pendingMatches.forEach { match ->
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = if (catalogEntries.isEmpty()) {
                        AnimeCatalogAvailability.NOT_FOUND
                    } else {
                        AnimeCatalogAvailability.NOT_VERIFIED
                    },
                )
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    candidates = candidateStates.values.toList(),
                    message = if (catalogEntries.isEmpty()) {
                        AppStrings.get(R.string.animesearch_not_on_animesama)
                    } else {
                        AppStrings.get(R.string.animesearch_not_reliable)
                    },
                ),
            )
            return@flow
        }

        val entriesToVerify = rankedEntries.take(MAX_CATALOG_VERIFICATIONS)
        val verifiedDetails = LinkedHashMap<String, AnimeSamaDetails>()
        for (rankedEntry in entriesToVerify) {
            val details = try {
                directSlugMatch
                    ?.takeIf { it.entry.slug == rankedEntry.entry.slug }
                    ?.details
                    ?: catalogProvider.getDetails(rankedEntry.entry)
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
                            message = AppStrings.get(R.string.animesearch_page_unverified),
                            failure = notFound.toAnimeSamaFailure(),
                        ),
                    )
                    return@flow
                }
                continue
            } catch (failure: IOException) {
                val match = rankedEntry.kitsuMatch
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = AnimeCatalogAvailability.CHECK_FAILED,
                )
                emit(
                    AnimeSearchState(
                        phase = AnimeSearchPhase.ERROR,
                        candidates = candidateStates.values.toList(),
                        message = AppStrings.get(R.string.animesearch_check_failed),
                        failure = failure.toAnimeSamaFailure(),
                    ),
                )
                return@flow
            }
            val match = rankedEntry.kitsuMatch
            if (details != null) verifiedDetails[rankedEntry.entry.slug] = details
            val availability = when {
                details == null -> AnimeCatalogAvailability.NOT_FOUND
                // A later season of Kitsu ("2nd Season") is only offered by a page that holds that season.
                !details.holdsSeasonAnnouncedBy(match.metadata) -> AnimeCatalogAvailability.NO_EPISODES
                details.hasCatalogEpisodes -> AnimeCatalogAvailability.AVAILABLE
                else -> AnimeCatalogAvailability.NO_EPISODES
            }
            val confirmedEntry = rankedEntry.entry.takeIf { details != null }
            // Several pages can resemble the same title ("black-bullet" and "black-butler"): the pages are
            // verified from the closest to the least similar, so the page already confirmed with episodes is
            // kept and a later neighbour, with or without episodes, does not take the title from it.
            if (candidateStates[match.metadata.kitsuId]?.availability == AnimeCatalogAvailability.AVAILABLE) {
                continue
            }
            candidateStates[match.metadata.kitsuId] = match.toCandidate(availability, confirmedEntry)
            writeMapping(match.metadata, availability, confirmedEntry)
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.VERIFYING_ANIME_SAMA,
                    candidates = candidateStates.values.toList(),
                    message = AppStrings.get(R.string.animesearch_in_progress),
                ),
            )
        }

        // The later seasons of a series Kitsu lists as separate titles ("Sousou no Frieren 2nd Season") are
        // seasons of the page already confirmed for the series, when that page holds the season.
        pendingMatches.filter { match ->
            candidateStates[match.metadata.kitsuId]?.availability == AnimeCatalogAvailability.VERIFYING
        }.forEach { match ->
            if (!match.metadata.mayBeLaterSeason()) return@forEach
            val season = firstAnimeSeasonNumber(match.metadata.titles()) ?: return@forEach
            if (season < 2) return@forEach
            val baseTitles = match.metadata.titles().map(::withoutAnimeSeasonMarker).filter(String::isNotBlank)
            val entry = verifiedDetails.entries
                .filter { (slug, details) ->
                    details.hasCatalogEpisodes &&
                        details.holdsSeason(season) &&
                        candidateStates.values.any { it.availability == AnimeCatalogAvailability.AVAILABLE && it.catalogEntry?.slug == slug }
                }
                .mapNotNull { (slug, details) ->
                    val score = baseTitles.maxOfOrNull { scoreAnimeTitle(details.title, it) } ?: 0
                    if (score >= SEQUEL_PAGE_MIN_SCORE) slug to score else null
                }
                .maxByOrNull { it.second }
                ?.first
                ?.let { slug -> candidateStates.values.firstNotNullOfOrNull { it.catalogEntry?.takeIf { entry -> entry.slug == slug } } }
                ?: return@forEach
            candidateStates[match.metadata.kitsuId] = match.toCandidate(AnimeCatalogAvailability.AVAILABLE, entry)
            writeMapping(match.metadata, AnimeCatalogAvailability.AVAILABLE, entry)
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
                candidates = candidateStates.values.distinctBy(::candidateKey),
                message = AppStrings.get(R.string.animesearch_done),
            ),
        )
    }

    /** Result of the catalogue side of a search: a page found by slug, or else the site search. */
    private class CatalogLookup(
        val directMatch: AnimeSamaSlugMatch?,
        val attempt: SearchAttempt<List<AnimeSamaSearchEntry>>,
    )

    private suspend fun lookUpCatalog(userQuery: String): CatalogLookup {
        val direct = try {
            catalogProvider.findBySlug(animeSamaSearchQuery(userQuery))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            // A server error on one page does not say the search endpoint is down: try it. A connection
            // that cannot be made would fail again, minutes of timeouts later: report it right away.
            if (failure.isConnectionFailure()) return CatalogLookup(null, SearchAttempt.Failure(failure))
            null
        }
        val searched = captureSearchAttempt { loadCatalogResults(userQuery) }
        if (direct != null) {
            // The typed words are also a franchise page ("naruto"): its seasons, spin-offs and sequels
            // ("naruto-shippuden") are other pages, so the site search still completes the list. A failed
            // search leaves the page that was found.
            val others = (searched as? SearchAttempt.Success)?.value.orEmpty()
                .filter { it.slug != direct.entry.slug }
            return CatalogLookup(direct, SearchAttempt.Success(listOf(direct.entry) + others))
        }
        return CatalogLookup(null, searched)
    }

    private fun directMatchOnlyState(match: AnimeSamaSlugMatch) = AnimeSearchState(
        phase = AnimeSearchPhase.COMPLETE,
        candidates = listOf(match.toCandidate()),
        message = AppStrings.get(R.string.animesearch_confirmed),
    )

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

    /** Site search, cached: a hit lasts [CATALOG_SEARCH_CACHE_TTL_MS], an empty answer only [NEGATIVE_CATALOG_CACHE_TTL_MS]. */
    private suspend fun loadCatalogResults(query: String): List<AnimeSamaSearchEntry> {
        val key = "anime-sama:search:v2:${catalogSearchKey(query)}"
        val cached = cache.get(key, nowMillis())
        if (cached != null) {
            try {
                return json.decodeFromString<List<AnimeSamaSearchEntry>>(cached)
            } catch (_: SerializationException) {
                cache.remove(key)
            }
        }

        val results = catalogProvider.search(query)
        val ttl = if (results.isEmpty()) NEGATIVE_CATALOG_CACHE_TTL_MS else CATALOG_SEARCH_CACHE_TTL_MS
        cache.put(
            key = key,
            payload = json.encodeToString(results),
            expiresAt = nowMillis() + ttl,
        )
        return results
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

    /** The Kitsu title (or alias) closest to what was typed; the shortest wins a tie. */
    private fun preferredCatalogQuery(
        userQuery: String,
        canonicalQuery: String,
        metadata: KitsuMetadata,
    ): String =
        (listOf(metadata.title) + metadata.alternativeTitles)
            .filter(String::isNotBlank)
            .sortedWith(
                compareByDescending<String> {
                    maxOf(scoreAnimeTitle(userQuery, it), scoreAnimeTitle(canonicalQuery, it))
                }.thenBy(String::length),
            )
            .firstOrNull()
            ?: canonicalQuery

    private fun catalogSearchKey(query: String): String =
        query.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")

    private fun candidateKey(candidate: AnimeSearchCandidate): String =
        candidate.anime.externalIds.kitsuId?.let { "kitsu:$it" } ?: candidate.catalogEntry?.slug ?: candidate.anime.id

    private fun KitsuMetadata.titles(): List<String> = listOf(title) + alternativeTitles

    /**
     * A TV title is taken for a later season of its page; a special, a film, or the second part of a season
     * (whose episodes Kitsu numbers again from 1) is not, as it would be played from the wrong episodes.
     */
    private fun KitsuMetadata.mayBeLaterSeason(): Boolean =
        subtype.equals("TV", ignoreCase = true) && titles().none { PART_MARKER.containsMatchIn(it) }

    private fun AnimeSamaDetails.holdsSeason(number: Int): Boolean =
        seasons.any { it.contentType == "Série" && it.seasonNumber == number }

    /** True for a first season, and for a later season ("2nd Season") only when this page holds it. */
    private fun AnimeSamaDetails.holdsSeasonAnnouncedBy(metadata: KitsuMetadata): Boolean {
        val announced = firstAnimeSeasonNumber(metadata.titles())?.takeIf { it >= 2 } ?: return true
        return holdsSeason(announced)
    }

    private fun bestTitleScore(title: String, metadata: KitsuMetadata): Int =
        (listOf(metadata.title) + metadata.alternativeTitles)
            .maxOfOrNull { scoreAnimeTitle(title, it) }
            ?: 0

    private fun rankCatalogEntries(
        entries: List<AnimeSamaSearchEntry>,
        matches: List<com.darkflix.tv.data.metadata.KitsuTitleMatch>,
    ): List<RankedCatalogEntry> =
        entries.mapNotNull { entry ->
            val bestMatch = matches.maxWithOrNull(
                compareBy<com.darkflix.tv.data.metadata.KitsuTitleMatch> {
                    bestTitleScore(entry.title, it.metadata)
                }
                    // The page of a series belongs to its first season, not to a later one ("2nd Season").
                    .thenBy { if (firstAnimeSeasonNumber(it.metadata.titles()).let { n -> n == null || n < 2 }) 1 else 0 }
                    .thenBy { it.score }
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

    /** A page the site confirmed by its slug when Kitsu does not know the title. */
    private fun AnimeSamaSlugMatch.toCandidate(): AnimeSearchCandidate {
        val anime = Media(
            id = "as:${entry.slug}",
            title = details.title,
            synopsis = details.synopsis.orEmpty(),
            type = MediaType.ANIME,
            posterUrl = details.posterUrl ?: entry.posterUrl,
            sources = listOf(ProviderRef(providerId = ANIME_SAMA_PROVIDER_ID, itemId = entry.slug, locator = entry.detailUrl)),
            isFilm = details.isFilm,
            availableLanguages = details.availableLanguages,
            languageSeasonUrls = details.languageSeasonUrls,
            catalogPosterUrl = entry.posterUrl,
        )
        return AnimeSearchCandidate(
            anime = anime,
            availability = AnimeCatalogAvailability.AVAILABLE,
            matchScore = 100,
            catalogEntry = entry,
        )
    }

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
        /** How close a page title must be to a series title (season marker removed) to hold its later seasons. */
        const val SEQUEL_PAGE_MIN_SCORE = 86

        /** "Part 2", "2nd Part", "Cour 2": a split season. */
        val PART_MARKER = Regex("""\b(?:part|cour|partie)\s*\d|\b\d(?:st|nd|rd|th)\s+(?:part|cour)\b""", RegexOption.IGNORE_CASE)
        const val MIN_CATALOG_MATCH_SCORE = 55
        const val KITSU_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
        const val EMPTY_KITSU_CACHE_TTL_MS = 2L * 60L * 1000L
        const val AVAILABLE_MAPPING_TTL_MS = 7L * 24L * 60L * 60L * 1000L
        const val NEGATIVE_MAPPING_TTL_MS = 6L * 60L * 60L * 1000L
        const val NEGATIVE_CATALOG_CACHE_TTL_MS = 10L * 60L * 1000L
        const val CATALOG_SEARCH_CACHE_TTL_MS = 30L * 60L * 1000L
        const val MIN_QUERY_LENGTH = 2
        /** Must match AnimeSamaProvider.info.id. */
        const val ANIME_SAMA_PROVIDER_ID = "anime-sama"
    }
}

/** `Beast Tamer` becomes `beast-tamer`, the form of a catalogue slug and of a hyphenated site search. */
internal fun animeSamaSearchQuery(title: String): String =
    normalizeAnimeTitle(title).replace(' ', '-').trim('-')

/**
 * True when no usable answer came back because the connection itself failed (DNS, connect, TLS, timeout): asking
 * again with another wording is pointless. An HTTP error or an empty answer says something about this endpoint
 * only, so another query may still work.
 */
private fun Throwable.isConnectionFailure(): Boolean =
    this is IOException && this !is AnimeSamaHttpException && this !is EmptyResponseException
