package com.darkflix.tv.providers.animesama

import com.darkflix.tv.core.SafeDns
import com.darkflix.tv.data.catalog.AnimeSamaCatalogSource
import com.darkflix.tv.data.catalog.AnimeSamaDomainManager
import com.darkflix.tv.data.catalog.AnimeSamaDomainResolver
import com.darkflix.tv.data.catalog.AnimeSamaHtmlConnector
import com.darkflix.tv.data.catalog.AnimeSamaHttpClient
import com.darkflix.tv.data.catalog.AnimeSamaPlayback
import com.darkflix.tv.data.catalog.AnimeSamaPlaybackProvider
import com.darkflix.tv.data.metadata.KitsuMetadataProvider
import com.darkflix.tv.data.metadata.MetadataProvider
import com.darkflix.tv.data.metadata.TmdbMetadataProvider
import com.darkflix.tv.data.search.AnimeSearchCache
import com.darkflix.tv.data.search.AnimeSearchRepository
import com.darkflix.tv.provider.ProviderCache
import com.darkflix.tv.provider.ProviderContext
import java.util.concurrent.TimeUnit

/** Collaborators of [AnimeSamaProvider]; tests build their own with fakes. */
internal class AnimeSamaDependencies(
    val site: AnimeSamaCatalogSource,
    val playback: AnimeSamaPlayback,
    val metadata: MetadataProvider,
    val thumbnails: EpisodeThumbnailSource,
    val searchRepository: AnimeSearchRepository,
    /** Restores and, after a failure, refreshes the active Anime-Sama host; null in tests. */
    val domain: AnimeSamaDomainManager? = null,
) {
    companion object {
        fun create(context: ProviderContext): AnimeSamaDependencies {
            // One client, hence one rate limiter, for the connector and the playback provider.
            // Redirects are not configured here: AnimeSamaHttpClient follows them only through its own
            // allow-list interceptor. SafeDns is installed on this client only, never on the shared one.
            val safeClient = context.httpClient.newBuilder()
                .cache(null) // playback tokens must never come from a disk cache
                .dns(SafeDns(context.httpClient.dns))
                .build()
            // The active host is saved in the shared provider cache and resolved again only after a failure.
            val domain = AnimeSamaDomainManager(
                resolver = AnimeSamaDomainResolver(
                    client = safeClient.newBuilder()
                        .connectTimeout(5, TimeUnit.SECONDS)
                        .readTimeout(5, TimeUnit.SECONDS)
                        .callTimeout(8, TimeUnit.SECONDS)
                        .build(),
                ),
                cache = context.cache,
            )
            val siteHttp = AnimeSamaHttpClient(
                client = safeClient.newBuilder()
                    .connectTimeout(10, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .callTimeout(15, TimeUnit.SECONDS)
                    .build(),
                domain = domain,
            )
            val site = AnimeSamaHtmlConnector(siteHttp)
            val metadata = KitsuMetadataProvider(context.httpClient)
            val tmdb = TmdbMetadataProvider(
                tokenSource = { context.config("tmdb", "readAccessToken") },
                client = context.httpClient,
                languages = { context.language().tmdbLanguages },
            )
            return AnimeSamaDependencies(
                site = site,
                playback = AnimeSamaPlaybackProvider(siteHttp),
                metadata = metadata,
                thumbnails = EpisodeThumbnailSource { title, alternatives, season ->
                    tmdb.episodeThumbnails(title, alternatives, season)
                },
                searchRepository = AnimeSearchRepository(
                    metadataProvider = metadata,
                    catalogProvider = site,
                    cache = ProviderCacheSearchAdapter(context.cache),
                ),
                domain = domain,
            )
        }
    }
}

/** Lets [AnimeSearchRepository] store its Kitsu results and Anime-Sama mappings in the shared provider cache. */
internal class ProviderCacheSearchAdapter(
    private val cache: ProviderCache,
    private val clock: () -> Long = System::currentTimeMillis,
) : AnimeSearchCache {
    override suspend fun get(key: String, now: Long): String? = cache.get(PREFIX + key)

    override suspend fun put(key: String, payload: String, expiresAt: Long) {
        val ttl = expiresAt - clock()
        if (ttl > 0) cache.put(PREFIX + key, payload, ttl)
    }

    override suspend fun remove(key: String) = cache.remove(PREFIX + key)

    private companion object {
        const val PREFIX = "anime-sama:search:"
    }
}
