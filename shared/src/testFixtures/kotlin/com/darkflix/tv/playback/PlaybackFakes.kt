package com.darkflix.tv.playback

import com.darkflix.tv.data.local.FavoriteEntity
import com.darkflix.tv.data.local.LibraryDao
import com.darkflix.tv.data.local.MediaSnapshotEntity
import com.darkflix.tv.data.local.RecentlyViewedEntity
import com.darkflix.tv.data.local.SearchHistoryEntity
import com.darkflix.tv.data.local.WatchProgressEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.HumanVerifiedStreams
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.provider.ManualSourceVerification
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.ResolvableStreams
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.delay

/** Configurable provider for the playback tests. */
class FakeStreamProvider(
    id: String,
    private val streamDelay: Long = 0,
    private val streamsFor: (StreamRequest) -> List<StreamSource> = { emptyList() },
    private val details: Media? = null,
    private val episodes: List<Episode> = emptyList(),
    private val failResolve: Set<String> = emptySet(),
) : MediaProvider, ResolvableStreams, HumanVerifiedStreams {
    val streamRequests = mutableListOf<StreamRequest>()
    var episodesCalls = 0

    override val info = ProviderInfo(
        id = id,
        displayName = id.uppercase(),
        capabilities = ProviderCapability.entries.toSet(),
        supportedTypes = MediaType.entries.toSet(),
    )

    override suspend fun details(ref: ProviderRef): ProviderResult<Media> =
        details?.let { ProviderResult.Success(it) } ?: ProviderResult.Failure(ProviderError.NotFound())

    override suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> {
        episodesCalls++
        return ProviderResult.Success(episodes)
    }

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
        streamRequests += request
        delay(streamDelay)
        return ProviderResult.Success(streamsFor(request))
    }

    override suspend fun resolve(source: StreamSource): ProviderResult<StreamSource> =
        if (source.id in failResolve) {
            ProviderResult.Failure(ProviderError.Network("Lien expiré."))
        } else {
            ProviderResult.Success(source.copy(url = source.url + "?resolved", resolverKey = null))
        }

    override suspend fun prepareVerification(source: StreamSource): ProviderResult<StreamSource> =
        if (source.id in failResolve) {
            ProviderResult.Failure(ProviderError.Network("Portail injoignable."))
        } else {
            ProviderResult.Success(
                source.copy(manualVerification = source.manualVerification?.copy(siteKeyModuleUrl = "https://portal.example/key.js")),
            )
        }

    override suspend fun resolveAfterVerification(source: StreamSource, verificationToken: String): ProviderResult<StreamSource> =
        if (verificationToken == "refused") {
            ProviderResult.Failure(ProviderError.Unauthorized("Refusé."))
        } else {
            ProviderResult.Success(source.copy(url = source.url + "?verified", resolverKey = null))
        }
}

/** The same source, which the viewer must pass a check to play. */
fun StreamSource.behindCheck() =
    copy(manualVerification = ManualSourceVerification("https://portal.example", siteKeyModuleUrl = null, action = "test"))

fun managerOf(vararg providers: MediaProvider) = ProviderManager(
    providers = providers.toList(),
    settings = InMemoryProviderSettings(),
    cache = TwoLevelProviderCache(store = null),
    timeoutMillis = 5_000,
    workContext = kotlin.coroutines.EmptyCoroutineContext,
)

fun episode(number: Int, season: Int = 1) =
    Episode(id = "s${season}e$number", number = number, title = "Épisode $number", seasonNumber = season)

fun season(number: Int = 1, episodes: List<Episode> = emptyList(), providerId: String = "a") =
    Season(id = "season-$number", number = number, title = "Saison $number", episodes = episodes, providerId = providerId)

fun series(vararg providerIds: String, seasons: List<Season> = emptyList()) = Media(
    id = "tmdb:tv:1",
    title = "Série",
    type = MediaType.SERIES,
    seasons = seasons,
    sources = providerIds.map { ProviderRef(it, "item-$it") },
)

fun source(
    providerId: String,
    id: String,
    language: String? = null,
    quality: String? = null,
    kind: StreamKind = StreamKind.HLS,
    label: String = id,
) = StreamSource(
    providerId = providerId,
    id = id,
    label = label,
    url = "https://$providerId.example/$id.m3u8",
    kind = kind,
    qualityLabel = quality,
    language = language,
    resolverKey = "key-$id",
)

/** In-memory [LibraryDao] covering what the source picker uses. */
class FakeLibraryDao : LibraryDao {
    private val snapshots = mutableMapOf<String, String>()
    private val progressRows = MutableStateFlow<Map<String, WatchProgressEntity>>(emptyMap())
    val viewed = mutableListOf<String>()

    override suspend fun upsertSnapshot(item: MediaSnapshotEntity) {
        snapshots[item.mediaId] = item.payload
    }

    override suspend fun snapshot(mediaId: String): String? = snapshots[mediaId]
    override suspend fun snapshots(mediaIds: List<String>): List<String> = mediaIds.mapNotNull(snapshots::get)
    override fun favoritePayloads(): Flow<List<String>> = flowOf(emptyList())
    override fun favoriteIds(): Flow<List<String>> = flowOf(emptyList())
    override suspend fun setFavorite(item: FavoriteEntity) = Unit
    override suspend fun removeFavorite(mediaId: String) = Unit
    override suspend fun isFavorite(mediaId: String): Boolean = false

    override suspend fun markViewed(item: RecentlyViewedEntity) {
        viewed += item.mediaId
    }

    override fun recentlyViewedPayloads(limit: Int): Flow<List<String>> = flowOf(emptyList())
    override suspend fun clearRecentlyViewed() = Unit

    override suspend fun upsertProgress(item: WatchProgressEntity) {
        progressRows.value = progressRows.value + (item.key to item)
    }

    override suspend fun progress(key: String): WatchProgressEntity? = progressRows.value[key]
    override fun progressForMedia(mediaId: String): Flow<List<WatchProgressEntity>> = flowOf(emptyList())
    override fun latestProgressPerMedia(limit: Int): Flow<List<WatchProgressEntity>> = flowOf(emptyList())
    override suspend fun clearProgressForMedia(mediaId: String) = Unit
    override suspend fun clearProgress() = Unit
    override suspend fun recordSearch(item: SearchHistoryEntity) = Unit
    override fun recentSearches(limit: Int): Flow<List<String>> = flowOf(emptyList())
    override suspend fun clearSearchHistory() = Unit
}
