package com.darkflix.tv.providers.streambert

import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource

/**
 * StreamBert route catalog. Deliberately standalone: register it in ProviderRegistry when the app
 * wiring is ready to expose the provider.
 */
class StreamBertProvider internal constructor(
    private val context: ProviderContext,
    private val identityResolver: StreamBertIdentityResolver,
) : MediaProvider {
    constructor(context: ProviderContext) : this(context, StreamBertIdentityResolver(context))

    override val info = ProviderInfo(
        id = PROVIDER_ID,
        displayName = "StreamBert",
        capabilities = setOf(ProviderCapability.STREAMS),
        // TMDB files non-Japanese animation as CARTOON and documentaries as DOCUMENTARY: both
        // play on the same embed routes as a series or a film, so they must not be filtered out.
        supportedTypes = setOf(
            MediaType.MOVIE,
            MediaType.SERIES,
            MediaType.ANIME,
            MediaType.CARTOON,
            MediaType.DOCUMENTARY,
        ),
        description = "Lecteurs web externes; certaines sources nécessitent des identifiants IMDb, " +
            "Kinopoisk ou AniList. Un jeton TMDB sert uniquement aux correspondances absentes.",
        descriptionKey = Texts.provider_streambert_description,
        configFields = listOf(
            ProviderConfigField(
                key = TMDB_TOKEN_KEY,
                label = "Jeton de lecture TMDB (v4)",
                secret = true,
                hint = "Optionnel si les identifiants TMDB sont déjà connus",
                labelKey = Texts.provider_tmdb_token,
                hintKey = Texts.provider_streambert_token_hint,
            ),
        ),
    )

    /** Lists every requested route, including unavailable routes and their explanation. */
    suspend fun routes(request: StreamRequest): List<StreamBertRoute> {
        val media = request.media
        val identity = identityResolver.resolve(
            media = media,
            season = request.season,
            episodeNumber = request.episode?.number,
        )
        val hasTmdbToken = context.config(PROVIDER_ID, TMDB_TOKEN_KEY)?.isNotBlank() == true
        return StreamBertSource.entries.map { source ->
            val url = buildStreamBertSourceUrl(source, identity)
            if (url != null && isAllowedStreamBertSourceUrl(url)) {
                StreamBertRoute(source = source, url = url)
            } else {
                StreamBertRoute(
                    source = source,
                    url = null,
                    unavailableReason = unavailableStreamBertReason(source, identity, hasTmdbToken),
                )
            }
        }
    }

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> =
        ProviderResult.Success(
            routes(request).map { route ->
                route.url?.let { url ->
                    StreamSource(
                        providerId = PROVIDER_ID,
                        id = route.source.name.lowercase(),
                        label = route.source.displayName,
                        url = url,
                        kind = StreamKind.WEB_EMBED,
                        // A StreamBert route's audio track is not declared by the embed URL: never copy
                        // Season.language (whose default is VOSTFR, even on non-anime series).
                        language = null,
                        navigationAllowedHosts = setOf(route.source.host),
                    )
                } ?: StreamSource(
                    providerId = PROVIDER_ID,
                    id = route.source.name.lowercase(),
                    label = route.source.displayName,
                    url = "",
                    kind = StreamKind.WEB_EMBED,
                    language = null,
                    unavailabilityReason = route.unavailableReason,
                    navigationAllowedHosts = setOf(route.source.host),
                )
            },
        )

    companion object {
        const val PROVIDER_ID = "streambert"
        const val TMDB_TOKEN_KEY = "readAccessToken"
    }
}
