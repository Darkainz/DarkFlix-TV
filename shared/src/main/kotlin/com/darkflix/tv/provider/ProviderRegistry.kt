package com.darkflix.tv.provider

import com.darkflix.tv.providers.animesama.AnimeSamaProvider
import com.darkflix.tv.providers.archive.InternetArchiveProvider
import com.darkflix.tv.providers.bingebang.BingeBangProvider
import com.darkflix.tv.providers.cinemeta.CinemetaProvider
import com.darkflix.tv.providers.jellyfin.JellyfinProvider
import com.darkflix.tv.providers.kitsu.KitsuProvider
import com.darkflix.tv.providers.movix.MovixProvider
import com.darkflix.tv.providers.streambert.StreamBertProvider
import com.darkflix.tv.providers.tmdb.TmdbProvider
import com.darkflix.tv.core.ContentLanguage
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient

/**
 * Everything a provider may need from the app, given once at construction.
 * Providers read their user settings through [config] on every call, so a change in Settings
 * applies without restarting the app.
 */
class ProviderContext(
    val httpClient: OkHttpClient,
    val json: Json,
    val cache: ProviderCache,
    private val settings: ProviderSettingsStore,
    /** Build-time secrets (TMDB read token...). Empty strings when absent. */
    val buildSecrets: Map<String, String> = emptyMap(),
    /**
     * Language to ask metadata in (titles, synopses, episode names), read on every request so a change
     * in Settings applies at once. Anything cached from such a request must have it in its key.
     */
    val language: () -> ContentLanguage = { ContentLanguage.FRENCH },
) {
    fun config(providerId: String, key: String): String? = settings.configValue(providerId, key)
}

/**
 * The list of content sources compiled into the app.
 *
 * To add a source:
 * 1. create `providers/<name>/<Name>Provider.kt` implementing [MediaProvider];
 * 2. add one line below.
 * The ProviderManager, search, home rows, details, player and Settings pick it up automatically.
 */
object ProviderRegistry {
    fun create(context: ProviderContext): List<MediaProvider> = listOf(
        TmdbProvider(context),
        CinemetaProvider(context),
        KitsuProvider(context),
        InternetArchiveProvider(context),
        JellyfinProvider(context),
        AnimeSamaProvider(context),
        MovixProvider(context),
        StreamBertProvider(context),
        BingeBangProvider(context),
    )
}
