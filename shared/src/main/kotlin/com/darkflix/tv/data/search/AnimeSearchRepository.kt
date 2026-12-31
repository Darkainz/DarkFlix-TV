package com.darkflix.tv.data.search

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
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
                message = AppStrings.get(Texts.animesearch_searching),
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
                        message = AppStrings.get(Texts.animesearch_no_answer),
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
            // Kitsu has no French titles, the site does.
            when (val exact = captureSearchAttempt { findByExactHeading(userQuery, lookup) }) {
                is SearchAttempt.Success -> exact.value?.let {
                    emit(directMatchOnlyState(it))
                    return@flow
                }
                is SearchAttempt.Failure -> {
                    emit(
                        AnimeSearchState(
                            phase = AnimeSearchPhase.ERROR,
                            message = AppStrings.get(Texts.animesearch_page_unverified),
                            failure = exact.error.toAnimeSamaFailure(),
                        ),
                    )
                    return@flow
                }
            }
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.COMPLETE,
                    message = AppStrings.get(Texts.animesearch_no_match),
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
                message = AppStrings.get(Texts.animesearch_identified),
            ),
        )

        // The page found from its slug is confirmed by the site itself: it is tied to the Kitsu title that
        // resembles it most, and that title is verified again instead of being read from an older mapping.
        val directKitsuId = directSlugMatch?.let { directMatch ->
            rankCatalogEntries(listOf(directMatch.entry), matches).firstOrNull()?.kitsuMatch?.metadata?.kitsuId
        }
        if (directSlugMatch != null && directKitsuId == null) {
            emit(directMatchOnlyState(directSlugMatch))
            return@flow
        }

        val pendingMatches = mutableListOf<com.darkflix.tv.data.metadata.KitsuTitleMatch>()
        // The pages a title already holds, by slug.
        val confirmedPages = LinkedHashMap<String, ConfirmedPage>()
        // The page the title found by slug already held: it is verified again, so it may keep it.
        var heldByDirectTitle: String? = null
        for (match in matches) {
            var mapping = readMapping(match.metadata.kitsuId)
            if (match.metadata.kitsuId == directKitsuId) {
                heldByDirectTitle = mapping?.takeIf { it.availability == AnimeCatalogAvailability.AVAILABLE }?.entry?.slug
                mapping = null
            }
            if (mapping == null) {
                pendingMatches += match
            } else {
                candidateStates[match.metadata.kitsuId] = match.toCandidate(
                    availability = mapping.availability,
                    entry = mapping.entry,
                )
                mapping.entry
                    ?.takeIf { mapping.availability == AnimeCatalogAvailability.AVAILABLE }
                    ?.let { confirmedPages[it.slug] = ConfirmedPage(it, it.title, mapping.seasonNumbers) }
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
                message = AppStrings.get(Texts.animesearch_checking_matches),
            ),
        )

        var catalogEntries = (lookup.attempt as? SearchAttempt.Success)?.value.orEmpty()
        var catalogError = (lookup.attempt as? SearchAttempt.Failure)?.error
        // Every page is ranked against every title, confirmed ones included: ranked against the pending ones only,
        // a repeated search would hand the page of the series to whatever title is left over.
        var rankedEntries = rankCatalogEntries(catalogEntries, matches)
        val pendingIds = pendingMatches.mapTo(HashSet()) { it.metadata.kitsuId }
        // A page of an already settled series among the results says nothing about a pending title of another one.
        val settledTitles = matches.filter { it.metadata.kitsuId !in pendingIds }
            .flatMap { it.metadata.titles() }
            .map(::withoutAnimeSeasonMarker)
        val otherSeries = pendingMatches.firstOrNull { pending ->
            settledTitles.isNotEmpty() &&
                rankedEntries.none { it.kitsuMatch.metadata.kitsuId == pending.metadata.kitsuId } &&
                pending.metadata.titles().map(::withoutAnimeSeasonMarker).none { title ->
                    settledTitles.any { scoreAnimeTitle(title, it) >= SEQUEL_PAGE_MIN_SCORE }
                }
        }
        // Else, when the site did not know the user's wording, ask again with the title Kitsu resembles most.
        val fallbackMatch = otherSeries ?: matches.first().takeIf { rankedEntries.isEmpty() }
        if (fallbackMatch != null) {
            val fallbackQuery = animeSamaSearchQuery(
                preferredCatalogQuery(userQuery, canonicalQuery, fallbackMatch.metadata),
            )
            if (fallbackQuery.length >= MIN_QUERY_LENGTH &&
                catalogSearchKey(fallbackQuery) != catalogSearchKey(userQuery) &&
                catalogError?.isConnectionFailure() != true
            ) {
                when (val fallback = captureSearchAttempt { loadCatalogResults(fallbackQuery) }) {
                    is SearchAttempt.Success -> {
                        catalogEntries = if (rankedEntries.isEmpty()) {
                            fallback.value
                        } else {
                            (catalogEntries + fallback.value).distinctBy { it.slug }
                        }
                        catalogError = null
                        rankedEntries = rankCatalogEntries(catalogEntries, matches)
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
                    message = AppStrings.get(Texts.animesearch_check_failed),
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
                        AppStrings.get(Texts.animesearch_not_on_animesama)
                    } else {
                        AppStrings.get(Texts.animesearch_not_reliable)
                    },
                ),
            )
            return@flow
        }

        // A page is only verified for the title it belongs to, when that title is still pending. A confirmed
        // series page is not handed to a film, an OVA or ONA, a special or the second part of a season that
        // did not hold it already.
        val entriesToVerify = rankedEntries.filter { ranked ->
            val metadata = ranked.kitsuMatch.metadata
            val slug = ranked.entry.slug
            metadata.kitsuId in pendingIds &&
                (slug !in confirmedPages || metadata.isTvSeason() ||
                    (metadata.kitsuId == directKitsuId && slug == heldByDirectTitle))
        }.take(MAX_CATALOG_VERIFICATIONS)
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
                            message = AppStrings.get(Texts.animesearch_page_unverified),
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
                        message = AppStrings.get(Texts.animesearch_check_failed),
                        failure = failure.toAnimeSamaFailure(),
                    ),
                )
                return@flow
            }
            val match = rankedEntry.kitsuMatch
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
            val seasonNumbers = details?.seriesSeasonNumbers().orEmpty()
            if (details != null && availability == AnimeCatalogAvailability.AVAILABLE) {
                confirmedPages[rankedEntry.entry.slug] = ConfirmedPage(rankedEntry.entry, details.title, seasonNumbers)
            }
            writeMapping(match.metadata, availability, confirmedEntry, seasonNumbers)
            emit(
                AnimeSearchState(
                    phase = AnimeSearchPhase.VERIFYING_ANIME_SAMA,
                    candidates = candidateStates.values.toList(),
                    message = AppStrings.get(Texts.animesearch_in_progress),
                ),
            )
        }

        // The later seasons of a series Kitsu lists as separate titles ("Sousou no Frieren 2nd Season") are
        // seasons of the page already confirmed for the series, when that page holds the season.
        pendingMatches.filter { match ->
            candidateStates[match.metadata.kitsuId]?.availability == AnimeCatalogAvailability.VERIFYING
        }.forEach { match ->
            if (!match.metadata.isTvSeason()) return@forEach
            val season = firstAnimeSeasonNumber(match.metadata.titles()) ?: return@forEach
            if (season < 2) return@forEach
            val baseTitles = match.metadata.titles().map(::withoutAnimeSeasonMarker).filter(String::isNotBlank)
            val page = confirmedPages.values
                .filter { season in it.seasonNumbers }
                .mapNotNull { page ->
                    val score = if (page.entry.isAlsoKnownAs(baseTitles)) {
                        100
                    } else {
                        baseTitles.maxOfOrNull { scoreAnimeTitle(page.title, it) } ?: 0
                    }
                    if (score >= SEQUEL_PAGE_MIN_SCORE) page to score else null
                }
                .maxByOrNull { it.second }
                ?.first
                ?: return@forEach
            candidateStates[match.metadata.kitsuId] = match.toCandidate(AnimeCatalogAvailability.AVAILABLE, page.entry)
            writeMapping(match.metadata, AnimeCatalogAvailability.AVAILABLE, page.entry, page.seasonNumbers)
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
                message = AppStrings.get(Texts.animesearch_done),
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
            val found = (searched as? SearchAttempt.Success)?.value.orEmpty()
            // The page read from its address lists no other names: its search result does.
            val entry = found.firstOrNull { it.slug == direct.entry.slug }
                ?.let { direct.entry.copy(alternativeTitles = it.alternativeTitles) }
                ?: direct.entry
            val others = found.filter { it.slug != entry.slug }
            return CatalogLookup(
                AnimeSamaSlugMatch(entry, direct.details),
                SearchAttempt.Success(listOf(entry) + others),
            )
        }
        return CatalogLookup(null, searched)
    }

    /**
     * The result of the site search whose heading is exactly what was typed, when its page has episodes. Nothing
     * looser is accepted without Kitsu: the site answers with pages that merely resemble the query.
     */
    private suspend fun findByExactHeading(query: String, lookup: CatalogLookup): AnimeSamaSlugMatch? {
        val typed = normalizeAnimeTitle(query)
        val entry = (lookup.attempt as? SearchAttempt.Success)?.value
            ?.firstOrNull { normalizeAnimeTitle(it.title) == typed }
            ?: return null
        return loadExactPage(entry)?.let { AnimeSamaSlugMatch(entry, it) }
    }

    /**
     * The details of a page confirmed by its heading, null when it has no episodes. With no Kitsu title to be
     * mapped to, it is cached under its slug: a repeated search must not read it from the site each time.
     */
    private suspend fun loadExactPage(entry: AnimeSamaSearchEntry): AnimeSamaDetails? {
        val key = "anime-sama:exact:v1:${entry.slug}"
        val cached = cache.get(key, nowMillis())
        if (cached != null) {
            try {
                return json.decodeFromString<CachedExactPage>(cached).details
            } catch (_: SerializationException) {
                cache.remove(key)
            }
        }

        val details = try {
            catalogProvider.getDetails(entry)
        } catch (notFound: AnimeSamaHttpException) {
            if (notFound.statusCode != 404) throw notFound
            null
        }?.takeIf { it.hasCatalogEpisodes }
        val ttl = if (details == null) NEGATIVE_CATALOG_CACHE_TTL_MS else CATALOG_SEARCH_CACHE_TTL_MS
        cache.put(
            key = key,
            payload = json.encodeToString(CachedExactPage(details)),
            expiresAt = nowMillis() + ttl,
        )
        return details
    }

    private fun directMatchOnlyState(match: AnimeSamaSlugMatch) = AnimeSearchState(
        phase = AnimeSearchPhase.COMPLETE,
        candidates = listOf(match.toCandidate()),
        message = AppStrings.get(Texts.animesearch_confirmed),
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
        val key = "anime-sama:search:v3:${catalogSearchKey(query)}"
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
        seasonNumbers: List<Int> = emptyList(),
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
            seasonNumbers = seasonNumbers,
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
     * A TV title is taken for a season of its page; a special, a film, or the second part of a season
     * (whose episodes Kitsu numbers again from 1) is not, as it would be played from the wrong episodes.
     */
    private fun KitsuMetadata.isTvSeason(): Boolean =
        subtype.equals("TV", ignoreCase = true) && titles().none { PART_MARKER.containsMatchIn(it) }

    private fun AnimeSamaDetails.seriesSeasonNumbers(): List<Int> =
        seasons.filter { it.contentType == "Série" }.mapNotNull { it.seasonNumber }.distinct()

    /** True for a first season, and for a later season ("2nd Season") only when this page holds it. */
    private fun AnimeSamaDetails.holdsSeasonAnnouncedBy(metadata: KitsuMetadata): Boolean {
        val announced = firstAnimeSeasonNumber(metadata.titles())?.takeIf { it >= 2 } ?: return true
        return announced in seriesSeasonNumbers()
    }

    private fun bestTitleScore(title: String, metadata: KitsuMetadata): Int =
        (listOf(metadata.title) + metadata.alternativeTitles)
            .maxOfOrNull { scoreAnimeTitle(title, it) }
            ?: 0

    /** "Overlord II", "The Final Season": a sequel whose season number cannot be read from its titles. */
    private fun KitsuMetadata.isUnnumberedSequel(): Boolean =
        firstAnimeSeasonNumber(titles()) == null && titles().any { UNNUMBERED_SEQUEL.containsMatchIn(it) }

    private fun KitsuMetadata.isLaterSeason(): Boolean =
        (firstAnimeSeasonNumber(titles()) ?: 1) >= 2 || isUnnumberedSequel()

    /**
     * How well a page fits a Kitsu title: its heading by resemblance, its other names only when one is exactly a
     * name of the title (a mere prefix already scores 86). A result also lists the later seasons of a series, so
     * only a first TV season gets a high score from those names, still below an exact heading: "2nd Season" never
     * lets season 2 beat season 1, it only lets another title be found when nothing fits the page better. An
     * unnumbered TV sequel gets nothing from them: the page would play it as its first season.
     */
    private fun pageScore(entry: AnimeSamaSearchEntry, metadata: KitsuMetadata): Int {
        val heading = bestTitleScore(entry.title, metadata)
        if (!entry.isAlsoKnownAs(metadata.titles())) return heading
        if (metadata.isTvSeason() && metadata.isUnnumberedSequel()) return heading
        val isFirstSeason = metadata.isTvSeason() && !metadata.isLaterSeason()
        return maxOf(heading, if (isFirstSeason) OTHER_NAME_SCORE else MIN_CATALOG_MATCH_SCORE)
    }

    private fun AnimeSamaSearchEntry.isAlsoKnownAs(titles: List<String>): Boolean {
        val names = titles.map(::normalizeAnimeTitle).filterTo(HashSet()) { it.isNotEmpty() }
        // The site separates the names with commas, which some names hold: neighbours are also read together.
        return alternativeTitles.indices.any { from ->
            (from + 1..minOf(from + MAX_NAME_FRAGMENTS, alternativeTitles.size)).any { to ->
                normalizeAnimeTitle(alternativeTitles.subList(from, to).joinToString(" ")) in names
            }
        }
    }

    /** True when the heading or another name of the page is exactly a name of the title. */
    private fun AnimeSamaSearchEntry.names(metadata: KitsuMetadata): Boolean =
        bestTitleScore(title, metadata) == 100 || isAlsoKnownAs(metadata.titles())

    private fun rankCatalogEntries(
        entries: List<AnimeSamaSearchEntry>,
        matches: List<com.darkflix.tv.data.metadata.KitsuTitleMatch>,
    ): List<RankedCatalogEntry> {
        val ranked = entries.mapNotNull { entry ->
            val bestMatch = matches.maxWithOrNull(
                compareBy<com.darkflix.tv.data.metadata.KitsuTitleMatch> { pageScore(entry, it.metadata) }
                    // The page of a series belongs to its first season, not to a later one ("2nd Season").
                    .thenBy { if (it.metadata.isLaterSeason()) 0 else 1 }
                    // Named only by the other names of the page: the original work owns it, which also keeps out
                    // a sequel nothing marks as one.
                    .thenByDescending {
                        if (pageScore(entry, it.metadata) == OTHER_NAME_SCORE) it.metadata.releaseYear ?: Int.MAX_VALUE else 0
                    }
                    .thenBy { it.score }
                    // An Anime-Sama entry is a franchise page: on a tie, the TV series and then the
                    // original (oldest) work own it, not a film or special of the same franchise.
                    .thenBy { franchiseRank(it.metadata.subtype) }
                    .thenByDescending { it.metadata.releaseYear ?: Int.MAX_VALUE },
            ) ?: return@mapNotNull null
            val score = pageScore(entry, bestMatch.metadata)
            if (score < MIN_CATALOG_MATCH_SCORE) null else RankedCatalogEntry(entry, bestMatch, score)
        }.distinctBy { it.entry.slug }

        // Of the pages of one title, one naming it comes before those only resembling it ("X Gakuen" for "X").
        val namingSlugs = ranked.filter { it.entry.names(it.kitsuMatch.metadata) }.mapTo(HashSet()) { it.entry.slug }
        val namedIds = ranked.filter { it.entry.slug in namingSlugs }.mapTo(HashSet()) { it.kitsuMatch.metadata.kitsuId }
        return ranked.sortedWith(
            compareByDescending<RankedCatalogEntry> {
                if (it.kitsuMatch.metadata.kitsuId in namedIds && it.entry.slug !in namingSlugs) 0 else it.score
            }.thenByDescending { it.kitsuMatch.score },
        )
    }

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

    /** A page a title already holds, with the series seasons found on it. */
    private class ConfirmedPage(
        val entry: AnimeSamaSearchEntry,
        val title: String,
        val seasonNumbers: List<Int>,
    )

    private data class RankedCatalogEntry(
        val entry: AnimeSamaSearchEntry,
        val kitsuMatch: com.darkflix.tv.data.metadata.KitsuTitleMatch,
        val score: Int,
    )

    @Serializable
    private data class CachedExactPage(val details: AnimeSamaDetails?)

    @Serializable
    private data class CachedAnimeSamaMapping(
        val kitsuId: String,
        val canonicalTitle: String,
        val alternativeTitles: List<String>,
        val entry: AnimeSamaSearchEntry?,
        val availability: AnimeCatalogAvailability,
        val verifiedAt: Long,
        val seasonNumbers: List<Int> = emptyList(),
    )

    private fun mappingKey(kitsuId: String) = "anime-sama:mapping:v3:$kitsuId"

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
        /** A first season named under the heading of a page: just below an exact heading. */
        const val OTHER_NAME_SCORE = 99
        /** The most comma separated pieces read back as one name. */
        const val MAX_NAME_FRAGMENTS = 3

        /** A roman numeral from II to IX, or "Final Season". */
        val UNNUMBERED_SEQUEL = Regex("""(?<![\p{L}\d])(?:I{2,3}|IV|VI{0,3}|IX)(?![\p{L}\d'])|(?i:\bfinal\s+season\b)""")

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

/**
 * `Beast Tamer` becomes `beast-tamer`, the form of a catalogue slug and of a hyphenated site search. The site drops
 * apostrophes instead of hyphenating them (`l'Apothicaire` becomes `lapothicaire`).
 */
internal fun animeSamaSearchQuery(title: String): String =
    normalizeAnimeTitle(title.replace(APOSTROPHES, "")).replace(' ', '-').trim('-')

private val APOSTROPHES = Regex("['’‘ʼ]")

/**
 * True when no usable answer came back because the connection itself failed (DNS, connect, TLS, timeout): asking
 * again with another wording is pointless. An HTTP error or an empty answer says something about this endpoint
 * only, so another query may still work.
 */
private fun Throwable.isConnectionFailure(): Boolean =
    this is IOException && this !is AnimeSamaHttpException && this !is EmptyResponseException
