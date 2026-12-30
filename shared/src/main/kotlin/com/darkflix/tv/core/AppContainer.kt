package com.darkflix.tv.core

import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderSettingsStore
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/**
 * Manual dependency container: every long-lived object the view models need, built once.
 * Each platform builds its own; nothing below the UI layer creates its own singletons.
 */
interface AppContainer {
    /** For work that must outlive a screen (saving progress when the player closes). */
    val applicationScope: CoroutineScope
    val httpClient: OkHttpClient

    /** First-launch set-up progress (TMDB token screen). */
    val setupState: SetupState
    val providerSettings: ProviderSettingsStore
    val providerManager: ProviderManager
    val library: LibraryRepository
    /** Offline downloads: titles kept on the device, playable without a network. */
    val downloads: DownloadRepository
    /** Last language explicitly chosen in the download dialog, remembered across sessions. */
    val downloadLanguage: DownloadLanguagePreference
    /** Short in-app notices (a download that really started...), shown above every screen. */
    val notices: NoticeCenter
    val playerPreferences: PlayerPreferences

    /** Which sources played or failed to start, for the order of the list and "Lecture auto". */
    val sourceMemory: SourceMemory
    val playbackSessions: PlaybackSessionStore

    /** Whether there is a network that offers Internet access; true when that cannot be told. */
    fun isOnline(): Boolean

    /**
     * Whether the system has checked that this network reaches the Internet. Filtered networks may never
     * pass that check while streams work, so this only decides whether a failure is held against a source.
     */
    fun isNetworkValidated(): Boolean
}
