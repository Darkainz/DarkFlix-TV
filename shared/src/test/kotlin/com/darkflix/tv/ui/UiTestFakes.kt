package com.darkflix.tv.ui

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.local.FavoriteEntity
import com.darkflix.tv.data.local.LibraryDao
import com.darkflix.tv.data.local.MediaSnapshotEntity
import com.darkflix.tv.data.local.RecentlyViewedEntity
import com.darkflix.tv.data.local.SearchHistoryEntity
import com.darkflix.tv.data.local.WatchProgressEntity
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.CatalogSection
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import kotlin.coroutines.EmptyCoroutineContext

/** Replaces Dispatchers.Main (used by viewModelScope) with a test dispatcher. */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

/** Scriptable provider: every answer is a field the test sets. */
class FakeProvider(
    id: String,
    displayName: String = id.uppercase(),
    capabilities: Set<ProviderCapability> = ProviderCapability.entries.toSet(),
    configFields: List<ProviderConfigField> = emptyList(),
    enabledByDefault: Boolean = true,
) : MediaProvider, ResolvableStreams {
    override val info = ProviderInfo(
        id = id,
        displayName = displayName,
        capabilities = capabilities,
        supportedTypes = MediaType.entries.toSet(),
        enabledByDefault = enabledByDefault,
        description = "Source de test",
        configFields = configFields,
    )

    var searchDelay = 0L
    var searchResult: (String, Set<MediaType>) -> ProviderResult<List<Media>> = { _, _ -> ProviderResult.Success(emptyList()) }
    var catalogResult: (CatalogSection) -> ProviderResult<List<Media>> = { ProviderResult.Success(emptyList()) }
    var detailsResult: (ProviderRef) -> ProviderResult<Media> = { ProviderResult.Failure(ProviderError.NotFound()) }
    var episodesResult: (Season) -> ProviderResult<List<Episode>> = { ProviderResult.Success(emptyList()) }
    var streamsResult: (StreamRequest) -> ProviderResult<List<StreamSource>> = { ProviderResult.Success(emptyList()) }
    var resolveResult: (StreamSource) -> ProviderResult<StreamSource> = { ProviderResult.Success(it) }
    val searchedTypes = mutableListOf<Set<MediaType>>()
    var episodesCalls = 0
    val streamRequests = mutableListOf<StreamRequest>()

    override suspend fun search(query: String, types: Set<MediaType>): ProviderResult<List<Media>> {
        searchedTypes += types
        delay(searchDelay)
        return searchResult(query, types)
    }

    override suspend fun catalog(section: CatalogSection, page: Int) = catalogResult(section)

    override suspend fun details(ref: ProviderRef) = detailsResult(ref)

    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> {
        episodesCalls++
        return episodesResult(season)
    }

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
        streamRequests += request
        return streamsResult(request)
    }

    override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> = resolveResult(source)
}

fun testManager(vararg providers: MediaProvider, settings: InMemoryProviderSettings = InMemoryProviderSettings()) =
    ProviderManager(
        providers = providers.toList(),
        settings = settings,
        cache = TwoLevelProviderCache(store = null),
        timeoutMillis = 5_000,
        workContext = EmptyCoroutineContext,
    )

fun media(
    provider: String,
    title: String,
    type: MediaType = MediaType.MOVIE,
    seasons: List<Season> = emptyList(),
    synopsis: String = "",
) = Media(
    id = "$provider:$title",
    title = title,
    type = type,
    synopsis = synopsis,
    seasons = seasons,
    sources = listOf(ProviderRef(provider, title)),
)

fun episode(number: Int, season: Int = 1) = Episode(id = "s${season}e$number", number = number, title = "Épisode $number", seasonNumber = season)

fun season(number: Int, provider: String = "a", episodes: List<Episode> = emptyList()) =
    Season(id = "season-$number", number = number, title = "Saison $number", episodes = episodes, providerId = provider)

/** In-memory [LibraryDao] with the same ordering rules as the Room queries. */
class FakeLibraryDao : LibraryDao {
    private val snapshotsState = MutableStateFlow<Map<String, MediaSnapshotEntity>>(emptyMap())
    private val favoritesState = MutableStateFlow<Map<String, FavoriteEntity>>(emptyMap())
    private val viewedState = MutableStateFlow<Map<String, RecentlyViewedEntity>>(emptyMap())
    private val progressState = MutableStateFlow<Map<String, WatchProgressEntity>>(emptyMap())
    private val searchesState = MutableStateFlow<Map<String, SearchHistoryEntity>>(emptyMap())

    val viewedIds: Set<String> get() = viewedState.value.keys

    override suspend fun upsertSnapshot(item: MediaSnapshotEntity) {
        snapshotsState.value = snapshotsState.value + (item.mediaId to item)
    }

    override suspend fun snapshot(mediaId: String): String? = snapshotsState.value[mediaId]?.payload

    override suspend fun snapshots(mediaIds: List<String>): List<String> = mediaIds.mapNotNull { snapshotsState.value[it]?.payload }

    override fun favoritePayloads(): Flow<List<String>> = favoritesState.map { favorites ->
        favorites.values.sortedByDescending { it.savedAt }.mapNotNull { snapshotsState.value[it.mediaId]?.payload }
    }

    override fun favoriteIds(): Flow<List<String>> = favoritesState.map { it.keys.toList() }

    override suspend fun setFavorite(item: FavoriteEntity) {
        favoritesState.value = favoritesState.value + (item.mediaId to item)
    }

    override suspend fun removeFavorite(mediaId: String) {
        favoritesState.value = favoritesState.value - mediaId
    }

    override suspend fun isFavorite(mediaId: String): Boolean = mediaId in favoritesState.value

    override suspend fun markViewed(item: RecentlyViewedEntity) {
        viewedState.value = viewedState.value + (item.mediaId to item)
    }

    override fun recentlyViewedPayloads(limit: Int): Flow<List<String>> = viewedState.map { viewed ->
        viewed.values.sortedByDescending { it.viewedAt }.take(limit).mapNotNull { snapshotsState.value[it.mediaId]?.payload }
    }

    override suspend fun clearRecentlyViewed() {
        viewedState.value = emptyMap()
    }

    override suspend fun upsertProgress(item: WatchProgressEntity) {
        progressState.value = progressState.value + (item.key to item)
    }

    override suspend fun progress(key: String): WatchProgressEntity? = progressState.value[key]

    override fun progressForMedia(mediaId: String): Flow<List<WatchProgressEntity>> =
        progressState.map { rows -> rows.values.filter { it.mediaId == mediaId }.sortedByDescending { it.updatedAt } }

    override fun latestProgressPerMedia(limit: Int): Flow<List<WatchProgressEntity>> = progressState.map { rows ->
        rows.values.groupBy { it.mediaId }.values.map { group -> group.maxBy { it.updatedAt } }
            .sortedByDescending { it.updatedAt }
            .take(limit)
    }

    override suspend fun clearProgressForMedia(mediaId: String) {
        progressState.value = progressState.value.filterValues { it.mediaId != mediaId }
    }

    override suspend fun clearProgress() {
        progressState.value = emptyMap()
    }

    override suspend fun recordSearch(item: SearchHistoryEntity) {
        searchesState.value = searchesState.value + (item.query to item)
    }

    override fun recentSearches(limit: Int): Flow<List<String>> =
        searchesState.map { rows -> rows.values.sortedByDescending { it.searchedAt }.take(limit).map { it.query } }

    override suspend fun clearSearchHistory() {
        searchesState.value = emptyMap()
    }
}

/** A library over [FakeLibraryDao] with a monotonic clock. */
fun testLibrary(dao: FakeLibraryDao = FakeLibraryDao()): LibraryRepository {
    var now = 1_000L
    return LibraryRepository(dao, clock = { now++ }, decodeContext = EmptyCoroutineContext)
}
