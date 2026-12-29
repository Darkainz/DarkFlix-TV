package com.darkflix.tv.providers.bingebang

import com.darkflix.tv.core.Texts
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.tmdbEpisodeOf
import com.darkflix.tv.domain.model.tmdbSeasonOf
import com.darkflix.tv.provider.MediaProvider
import com.darkflix.tv.provider.ProviderCapability
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderError
import com.darkflix.tv.provider.ProviderInfo
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamRequest
import com.darkflix.tv.provider.StreamSource
import java.net.URI
import java.util.Locale

/**
 * BingeBang stream provider backed by the official BingeAPI embed service (`bingeapi.com` /
 * `bingeapi.st`), linked directly from BingeBang's official gateway (`bingebang.club`) and
 * domain guide (`bingebang.domains`).
 *
 * BingeAPI exposes only iframe embed endpoints addressed by TMDB or IMDb IDs (no public search,
 * catalog or metadata API). DarkFlix therefore registers it as a [ProviderCapability.STREAMS]
 * provider and delegates search/metadata to TMDB/Cinemeta/Kitsu and playback to the web player
 * (with `StreamCapturer` handing off HLS manifests to Media3 when exposed).
 *
 * Documentation verified from https://bingeapi.com/docs/:
 * - Movie: `https://bingeapi.st/embed/movie/{id}`
 * - TV: `https://bingeapi.st/embed/tv/{id}/{season}/{episode}` (season/episode >= 1; no specials)
 */
class BingeBangProvider(
    private val context: ProviderContext,
) : MediaProvider {

    override val info = ProviderInfo(
        id = PROVIDER_ID,
        displayName = "BingeBang",
        capabilities = setOf(ProviderCapability.STREAMS),
        supportedTypes = setOf(
            MediaType.MOVIE,
            MediaType.SERIES,
            MediaType.ANIME,
            MediaType.CARTOON,
            MediaType.DOCUMENTARY,
        ),
        enabledByDefault = true,
        description = "Lecteur web BingeAPI (lié officiellement à BingeBang) : multi-serveurs avec " +
            "bascule automatique et sous-titres (intégrés + OpenSubtitles). Nécessite un " +
            "identifiant TMDB ou IMDb. Aucune clé d’API requise.",
        descriptionKey = Texts.provider_bingebang_description,
        configFields = listOf(
            ProviderConfigField(
                key = EMBED_BASE_URL_KEY,
                label = "Serveur d’intégration",
                hint = "$DEFAULT_EMBED_BASE_URL (par défaut)",
                labelKey = Texts.provider_bingebang_embed_url,
                hintKey = Texts.provider_bingebang_embed_url_hint,
                optional = true,
            ),
            ProviderConfigField(
                key = SERVERS_KEY,
                label = "Ordre des serveurs",
                hint = "Optionnel, numéros séparés par des virgules (ex. 87,88,80)",
                labelKey = Texts.provider_bingebang_servers,
                hintKey = Texts.provider_bingebang_servers_hint,
                optional = true,
            ),
        ),
    )

    override suspend fun streams(request: StreamRequest): ProviderResult<List<StreamSource>> {
        val rawBaseUrl = context.config(PROVIDER_ID, EMBED_BASE_URL_KEY)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        val baseUrl = if (rawBaseUrl == null) {
            DEFAULT_EMBED_BASE_URL
        } else {
            normalizeEmbedBaseUrl(rawBaseUrl)
                ?: return ProviderResult.Failure(
                    ProviderError.NotConfigured("Adresse du serveur BingeBang invalide (HTTPS requis)."),
                )
        }
        val embedHost = hostOf(baseUrl)
            ?: return ProviderResult.Failure(
                ProviderError.NotConfigured("Hôte du serveur BingeBang invalide."),
            )

        val rawServers = context.config(PROVIDER_ID, SERVERS_KEY)
            ?.trim()
            ?.takeIf(String::isNotEmpty)
        val servers = if (rawServers == null) {
            null
        } else {
            normalizeServers(rawServers)
                ?: return ProviderResult.Failure(
                    ProviderError.NotConfigured(
                        "Ordre des serveurs BingeBang invalide (numéros séparés par des virgules).",
                    ),
                )
        }

        val media = request.media
        val contentId = resolveContentId(media)
            ?: return ProviderResult.Failure(
                ProviderError.NotFound("Identifiant TMDB ou IMDb introuvable pour BingeBang."),
            )

        val season = request.season
        val episode = request.episode
        val isMovie = media.isFilm ||
            media.type == MediaType.MOVIE ||
            season?.contentType.equals("Film", ignoreCase = true)

        if (!isMovie && (season == null || episode == null)) {
            return ProviderResult.Success(emptyList())
        }

        val seasonNumber = season.tmdbSeasonOf(episode?.number)
        val episodeNumber = season.tmdbEpisodeOf(episode?.number)
        if (!isMovie) {
            if (seasonNumber == 0) {
                return ProviderResult.Failure(
                    ProviderError.NotFound("Les épisodes spéciaux (saison 0) ne sont pas disponibles sur BingeBang."),
                )
            }
            if (seasonNumber == null || seasonNumber < 0 || episodeNumber == null || episodeNumber <= 0) {
                return ProviderResult.Failure(
                    ProviderError.NotFound("Coordonnées de saison ou d’épisode invalides pour BingeBang."),
                )
            }
        }

        val embedUrl = buildEmbedUrl(
            baseUrl = baseUrl,
            contentId = contentId,
            isMovie = isMovie,
            season = seasonNumber,
            episode = episodeNumber,
            servers = servers,
        ) ?: return ProviderResult.Failure(
            ProviderError.NotFound("Impossible de construire le lien BingeBang pour ce contenu."),
        )

        val sourceId = if (isMovie) {
            "movie-$contentId"
        } else {
            "tv-$contentId-s$seasonNumber-e$episodeNumber"
        }

        return ProviderResult.Success(
            listOf(
                StreamSource(
                    providerId = PROVIDER_ID,
                    id = sourceId,
                    label = "BingeBang · Multi-serveurs",
                    url = embedUrl,
                    kind = StreamKind.WEB_EMBED,
                    navigationAllowedHosts = setOf(embedHost),
                ),
            ),
        )
    }

    companion object {
        const val PROVIDER_ID = "bingebang"
        const val DEFAULT_EMBED_BASE_URL = "https://bingeapi.st"
        const val DEFAULT_EMBED_HOST = "bingeapi.st"
        const val EMBED_BASE_URL_KEY = "embedBaseUrl"
        const val SERVERS_KEY = "servers"

        private val POSITIVE_DIGITS = Regex("""^[1-9]\d*$""")
        private val IMDB_ID = Regex("""^tt\d+$""")
        private val SERVER_LIST = Regex("""^[1-9]\d*(?:,[1-9]\d*)*$""")

        /**
         * Returns the preferred identifier accepted by BingeAPI: a positive numeric TMDB ID first,
         * otherwise a valid IMDb ID (`tt...`). Returns null when neither is present or valid.
         */
        internal fun resolveContentId(media: Media): String? =
            knownTmdbId(media) ?: knownImdbId(media)

        internal fun knownTmdbId(media: Media): String? = sequenceOf(
            media.externalIds.tmdbId,
            media.id.takeIf { it.startsWith("tmdb:") }?.substringAfterLast(':'),
            media.sources.firstOrNull { it.providerId == "tmdb" }?.itemId?.substringAfterLast(':'),
        ).mapNotNull { candidate ->
            candidate?.trim()?.takeIf { POSITIVE_DIGITS.matches(it) }
        }.firstOrNull()

        internal fun knownImdbId(media: Media): String? = sequenceOf(
            media.externalIds.imdbId,
            media.id.takeIf { it.startsWith("imdb:") }?.substringAfter(':'),
            media.sources.firstOrNull { it.providerId.equals("imdb", ignoreCase = true) }?.itemId,
        ).mapNotNull { candidate ->
            candidate?.trim()?.takeIf { IMDB_ID.matches(it) }
        }.firstOrNull()

        /**
         * Validates an override embed origin: HTTPS only, no credentials, default port (443), and
         * no path/query/fragment.
         */
        internal fun normalizeEmbedBaseUrl(raw: String): String? {
            val uri = runCatching { URI(raw.trim().trimEnd('/')) }.getOrNull() ?: return null
            val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')?.takeIf { it.isNotBlank() } ?: return null
            val path = uri.rawPath.orEmpty()
            if (!uri.scheme.equals("https", ignoreCase = true) ||
                uri.userInfo != null ||
                (uri.port != -1 && uri.port != 443) ||
                (path.isNotEmpty() && path != "/") ||
                uri.rawQuery != null ||
                uri.rawFragment != null
            ) {
                return null
            }
            return "https://$host"
        }

        /** Normalizes a comma-separated list of positive numeric BingeAPI server IDs, or returns null. */
        internal fun normalizeServers(raw: String): String? {
            val compact = raw.split(',')
                .map(String::trim)
                .filter(String::isNotEmpty)
                .joinToString(",")
            return compact.takeIf { SERVER_LIST.matches(it) }
        }

        /**
         * Builds the documented BingeAPI iframe URL with options matching DarkFlix's own
         * player chrome (DarkFlix manages title, episodes, next episode, resume and subtitles).
         * `sub_lang` is intentionally omitted here so [com.darkflix.tv.playback.EmbedLanguage]
         * applies the user's live subtitle preference at playback time.
         */
        internal fun buildEmbedUrl(
            baseUrl: String = DEFAULT_EMBED_BASE_URL,
            contentId: String,
            isMovie: Boolean,
            season: Int? = null,
            episode: Int? = null,
            servers: String? = null,
        ): String? {
            val cleanBase = normalizeEmbedBaseUrl(baseUrl) ?: return null
            val cleanId = contentId.trim().takeIf { POSITIVE_DIGITS.matches(it) || IMDB_ID.matches(it) }
                ?: return null
            val path = if (isMovie) {
                "/embed/movie/$cleanId"
            } else {
                val s = season?.takeIf { it > 0 } ?: return null
                val e = episode?.takeIf { it > 0 } ?: return null
                "/embed/tv/$cleanId/$s/$e"
            }
            val query = linkedMapOf(
                "autoplay" to "1",
                "theme" to "dark",
                "title" to "0",
                "episodes" to "0",
                "next" to "0",
                "autonext" to "0",
                "pause_overlay" to "0",
                "resume" to "0",
                "right_click" to "0",
                "sub_os" to "1",
            )
            servers?.let(::normalizeServers)?.let { query["servers"] = it }
            val queryString = query.entries.joinToString("&") { (key, value) -> "$key=$value" }
            return "$cleanBase$path?$queryString"
        }

        private fun hostOf(url: String): String? =
            runCatching { URI(url).host?.lowercase(Locale.ROOT)?.trimEnd('.') }
                .getOrNull()
                ?.takeIf(String::isNotBlank)
    }
}
