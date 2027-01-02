package com.darkflix.tv.provider

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Episode
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.domain.model.Season

/**
 * Contract every DarkFlix content source implements.
 *
 * A provider declares what it can do through [ProviderInfo.capabilities]; every operation it does not
 * support keeps the default implementation, which returns [ProviderResult.Unsupported]. Adding a source
 * therefore means: implement this interface, then register a factory in [ProviderRegistry]. Nothing in
 * the UI, the search pipeline, or the player needs to change.
 *
 * Rules for implementations:
 * - Never throw for expected failures (network, parsing, not found): return [ProviderResult.Failure].
 *   [kotlinx.coroutines.CancellationException] must always propagate.
 * - Do the blocking work on an IO dispatcher; callers may be on the main thread.
 * - Respect the upstream service's rate limits inside the provider (the manager does not know them).
 * - Never invent metadata: leave unknown fields null/empty.
 */
interface MediaProvider {
    val info: ProviderInfo

    /** Free-text search. Results carry a [ProviderRef] pointing back at this provider. */
    suspend fun search(query: String, types: Set<MediaType> = MediaType.entries.toSet()): ProviderResult<List<Media>> =
        ProviderResult.Unsupported

    /** One page of a browseable section (home rows). */
    suspend fun catalog(section: CatalogSection, page: Int = 1): ProviderResult<List<Media>> =
        ProviderResult.Unsupported

    /** Full details for an item this provider returned (seasons may have empty episode lists). */
    suspend fun details(ref: ProviderRef): ProviderResult<Media> = ProviderResult.Unsupported

    /** Episodes of one season, loaded on demand. */
    suspend fun episodes(ref: ProviderRef, season: Season): ProviderResult<List<Episode>> =
        ProviderResult.Unsupported

    /**
     * Playable sources for a movie or an episode. [request] identifies the title by this provider's
     * [ProviderRef] when it has one, and always carries the merged [Media] so that a provider can match
     * by external id or title (e.g. a personal media server that indexes the same film).
     */
    suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> = ProviderResult.Unsupported
}

data class ProviderInfo(
    /** Stable identifier persisted in the database and in navigation keys. Never rename it. */
    val id: String,
    val displayName: String,
    val capabilities: Set<ProviderCapability>,
    val supportedTypes: Set<MediaType>,
    /** Higher wins when merged results disagree on a field (artwork, synopsis, ratings). */
    val metadataPriority: Int = 0,
    /** Whether a fresh install enables this provider. */
    val enabledByDefault: Boolean = true,
    /** Shown in Settings next to the toggle (licence, account requirement, legal notice). */
    val description: String = "",
    /** String resource of [description] in the app language; null when the source has none (then [description]). */
    val descriptionKey: TextKey? = null,
    /** Settings keys this provider reads (server URL, API key...). Rendered generically in Settings. */
    val configFields: List<ProviderConfigField> = emptyList(),
    /**
     * Longest time the ProviderManager waits for one call to this provider, or null for the default.
     * Set it for sources that must space their requests (rate limits) and answer slowly on a cold cache.
     */
    val timeoutMillis: Long? = null,
    /**
     * Id of the provider this one replaces for catalogue rows, search and title matching. While that
     * provider is ready (enabled, every config field filled), this one steps aside for those operations;
     * details and episodes of titles it already returned keep working.
     */
    val standsInFor: String? = null,
)

enum class ProviderCapability { SEARCH, CATALOG, METADATA, STREAMS }

data class ProviderConfigField(
    val key: String,
    val label: String,
    val secret: Boolean = false,
    val hint: String = "",
    /** String resources of [label] and [hint] in the app language; null to show the plain texts. */
    val labelKey: TextKey? = null,
    val hintKey: TextKey? = null,
    /** When true, an empty field does not mark the provider as needing configuration. */
    val optional: Boolean = false,
)

/** Home sections a provider may feed. A provider ignores the sections it cannot serve. */
enum class CatalogSection { TRENDING, NEW_RELEASES, MOVIES, SERIES, ANIME, DOCUMENTARIES, CARTOONS }

sealed interface ProviderResult<out T> {
    data class Success<T>(val value: T) : ProviderResult<T>
    data class Failure(val error: ProviderError) : ProviderResult<Nothing>
    data object Unsupported : ProviderResult<Nothing>
}

sealed interface ProviderError {
    val message: String

    data class Network(override val message: String = AppStrings.get(Texts.error_network)) : ProviderError
    data class Http(val code: Int, override val message: String = AppStrings.get(Texts.error_http, code)) : ProviderError
    data class Parsing(override val message: String = AppStrings.get(Texts.error_parsing)) : ProviderError
    /** The source answered 401/403: the token or API key is wrong, expired or revoked. */
    data class Unauthorized(override val message: String = AppStrings.get(Texts.error_unauthorized)) : ProviderError
    data class NotConfigured(override val message: String = AppStrings.get(Texts.error_not_configured)) : ProviderError
    data class NotFound(override val message: String = AppStrings.get(Texts.error_not_found)) : ProviderError
    data class Timeout(override val message: String = AppStrings.get(Texts.error_timeout)) : ProviderError
    data class Unknown(override val message: String = AppStrings.get(Texts.error_unknown)) : ProviderError
}

inline fun <T, R> ProviderResult<T>.map(transform: (T) -> R): ProviderResult<R> = when (this) {
    is ProviderResult.Success -> ProviderResult.Success(transform(value))
    is ProviderResult.Failure -> this
    ProviderResult.Unsupported -> ProviderResult.Unsupported
}

fun <T> ProviderResult<T>.getOrNull(): T? = (this as? ProviderResult.Success)?.value

data class StreamRequest(
    val media: Media,
    /** This provider's reference for [media], or null when the provider must match by itself. */
    val ref: ProviderRef?,
    val season: Season? = null,
    val episode: Episode? = null,
)

/** A playable source. Media3 plays every [StreamKind] except [StreamKind.WEB_EMBED]. */
data class StreamSource(
    val providerId: String,
    val id: String,
    val label: String,
    val url: String,
    val kind: StreamKind,
    val qualityLabel: String? = null,
    val language: String? = null,
    val subtitles: List<SubtitleTrack> = emptyList(),
    val headers: Map<String, String> = emptyMap(),
    /** Opaque value a provider can use to resolve the final URL lazily (see [ResolvableStreams]). */
    val resolverKey: String? = null,
    /** A human-completed challenge required before the provider can resolve this source. */
    val manualVerification: ManualSourceVerification? = null,
    /** A visible reason when this route exists but cannot serve the current title or identifiers. */
    val unavailabilityReason: String? = null,
    /** Extra host roots permitted for this embed; empty pins navigation to the source URL host. */
    val navigationAllowedHosts: Set<String> = emptySet(),
    /** The source as it was before being resolved, kept so its link can be asked for again. */
    val unresolved: StreamSource? = null,
) {
    val isPlayable: Boolean get() = url.isNotBlank() && unavailabilityReason.isNullOrBlank()

    /** Playable without asking the viewer anything first: the only sources the app may pick by itself. */
    val isReadyToPlay: Boolean get() = isPlayable && manualVerification == null
}

data class ManualSourceVerification(
    val portalUrl: String,
    /** The site's key module, looked up once the viewer has chosen the source: null in a list of sources. */
    val siteKeyModuleUrl: String?,
    val action: String,
    /** The name under which that module exports the key. */
    val siteKeyExport: String = "TURNSTILE_SITE_KEY",
)

enum class StreamKind { HLS, DASH, PROGRESSIVE, WEB_EMBED }

data class SubtitleTrack(
    val url: String,
    val language: String,
    val label: String,
    val mimeType: String = "text/vtt",
)

/**
 * Optional second step for providers whose sources must be resolved right before playback
 * (short-lived URLs). The player calls [resolve] when [StreamSource.resolverKey] is set.
 */
interface ResolvableStreams {
    suspend fun resolve(source: StreamSource): ProviderResult<StreamSource>
}

/** Optional second step for sources whose access must be verified by the viewer. */
interface HumanVerifiedStreams {
    /** [source] with everything its check needs, looked up when the viewer asks for it. */
    suspend fun prepareVerification(source: StreamSource): ProviderResult<StreamSource> = ProviderResult.Success(source)

    suspend fun resolveAfterVerification(
        source: StreamSource,
        verificationToken: String,
    ): ProviderResult<StreamSource>
}
