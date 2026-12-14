package com.darkflix.tv.playback

import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season
import com.darkflix.tv.provider.InMemoryProviderSettings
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
internal class FakeStreamProvider(
    id: String,
    private val streamDelay: Long = 0,
    private val streamsFor: (StreamRequest) -> List<StreamSource> = { emptyList() },
    private val details: Media? = null,
    private val episodes: List<Episode> = emptyList(),
    private val failResolve: Set<String> = emptySet(),
) : MediaProvider, ResolvableStreams {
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
}

internal fun managerOf(vararg providers: MediaProvider) = ProviderManager(
    providers = providers.toList(),
    settings = InMemoryProviderSettings(),
    cache = TwoLevelProviderCache(store = null),
    timeoutMillis = 5_000,
)

internal fun episode(number: Int, season: Int = 1) =
    Episode(id = "s${season}e$number", number = number, title = "Épisode $number", seasonNumber = season)

internal fun season(number: Int = 1, episodes: List<Episode> = emptyList(), providerId: String = "a") =
    Season(id = "season-$number", number = number, title = "Saison $number", episodes = episodes, providerId = providerId)

internal fun series(vararg providerIds: String, seasons: List<Season> = emptyList()) = Media(
    id = "tmdb:tv:1",
    title = "Série",
    type = MediaType.SERIES,
    seasons = seasons,
    sources = providerIds.map { ProviderRef(it, "item-$it") },
)

internal fun source(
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
