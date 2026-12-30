package com.darkflix.tv.desktop.data

import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.KeySecretBox
import com.darkflix.tv.core.SetupState
import com.darkflix.tv.core.StoredSetupState
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.local.RoomCacheStore
import com.darkflix.tv.desktop.update.DesktopUpdates
import com.darkflix.tv.desktop.update.GitHubReleases
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.StoredSourceMemory
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderRegistry
import com.darkflix.tv.provider.ProviderSecretFields
import com.darkflix.tv.provider.StoredProviderSettings
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** The [AppContainer] of the PC app; everything it saves lives in [directory]. */
class DesktopContainer(val directory: File) : AppContainer {
    private fun settingsFile(name: String) = JsonSettingsFile(File(directory, "$name.json"))

    /** Installed first so every later object can read localized text. */
    val appLanguage = DesktopLanguage(settingsFile("app_language")).also {
        directory.mkdirs()
        AppStrings.install(it)
    }

    override val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    override val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(File(directory, "cache/http"), 50L * 1024 * 1024))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            chain.proceed(
                if (request.header("User-Agent") != null) request
                else request.newBuilder().header("User-Agent", USER_AGENT).build(),
            )
        }
        .build()

    private val libraryDatabase = openDatabase<LibraryDatabase>(File(directory, "library.db"))
    private val cacheDatabase = openDatabase<CacheDatabase>(File(directory, "cache/answers.db").also { it.parentFile.mkdirs() })

    private val secretFields = ProviderSecretFields()
    private val secretKey = WindowsSecretKey(File(directory, "secrets.key"))

    override val providerSettings = StoredProviderSettings(
        file = settingsFile(StoredProviderSettings.FILE_NAME),
        secretBox = KeySecretBox(secretKey::get),
        secretFields = secretFields,
    )

    override val setupState: SetupState = StoredSetupState(settingsFile(StoredSetupState.FILE_NAME))

    private val providerCache = TwoLevelProviderCache(RoomCacheStore(cacheDatabase.cacheDao()))

    private val providers = ProviderRegistry.create(
        ProviderContext(
            httpClient = httpClient,
            json = json,
            cache = providerCache,
            settings = providerSettings,
            language = appLanguage::content,
        ),
    )

    init {
        secretFields.register(providers.map { it.info })
    }

    override val providerManager = ProviderManager(
        providers = providers,
        settings = providerSettings,
        cache = providerCache,
        json = json,
        language = appLanguage::content,
    )

    override val library = LibraryRepository(libraryDatabase.libraryDao(), json)

    // The PC app has no offline player: the downloads tab stays empty.
    override val downloads: DownloadRepository = DownloadRepository.unavailable()

    override val downloadLanguage = DownloadLanguagePreference(settingsFile(DownloadLanguagePreference.FILE_NAME))

    override val notices = com.darkflix.tv.core.NoticeCenter()

    override val playerPreferences = PlayerPreferences(settingsFile(PlayerPreferences.FILE_NAME))

    override val sourceMemory: SourceMemory = StoredSourceMemory(settingsFile(StoredSourceMemory.FILE_NAME))

    override val playbackSessions = PlaybackSessionStore()

    val updates = DesktopUpdates(GitHubReleases(), applicationScope)

    // Windows has no simple equivalent: a failed request says so itself.
    override fun isOnline(): Boolean = true

    override fun isNetworkValidated(): Boolean = true

    private companion object {
        const val USER_AGENT = "DarkFlix/0.3 (Windows)"
    }
}
