package com.darkflix.tv.core

import android.app.Application
import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.darkflix.tv.BuildConfig
import com.darkflix.tv.data.update.AppUpdateManager
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.local.DarkFlixCacheDatabase
import com.darkflix.tv.data.local.DarkFlixDatabase
import com.darkflix.tv.data.local.DarkFlixDownloadDatabase
import com.darkflix.tv.data.local.RoomCacheStore
import com.darkflix.tv.download.DownloadLanguagePreference
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.Media3DownloadEngine
import androidx.media3.datasource.cache.Cache as Media3Cache
import com.darkflix.tv.playback.PlayerPreferences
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

/** The [AppContainer] of the Android app. Screens get it through [appContainer]. */
class AndroidAppContainer(context: Context) : AppContainer {
    private val appContext = context.applicationContext

    /** Interface and metadata language; installed first so every later object can read localized text. */
    val appLanguage: AppLanguageStore = AppLanguageStore(appContext).also(AppStrings::install)

    override val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val json: Json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    /**
     * Shared HTTP client: one connection pool and one 50 MB disk cache for every provider.
     * Providers that need other timeouts derive a client with `httpClient.newBuilder()`, which shares
     * the pool and the cache.
     */
    override val httpClient: OkHttpClient = OkHttpClient.Builder()
        .cache(Cache(File(appContext.cacheDir, "http"), HTTP_CACHE_BYTES))
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(20, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            if (request.header("User-Agent") != null) {
                chain.proceed(request)
            } else {
                chain.proceed(request.newBuilder().header("User-Agent", USER_AGENT).build())
            }
        }
        .build()

    val database: DarkFlixDatabase = DarkFlixDatabase.create(appContext)
    val cacheDatabase: DarkFlixCacheDatabase = DarkFlixCacheDatabase.create(appContext)

    val providerCache = TwoLevelProviderCache(RoomCacheStore(cacheDatabase.cacheDao()))

    /** Which provider config fields are secret: filled as soon as the providers exist (they need the settings first). */
    private val secretFields = ProviderSecretFields()

    /** Provider settings; secret fields (TMDB token, Jellyfin API key) are encrypted with a Keystore key. */
    override val providerSettings = StoredProviderSettings(
        file = SharedPreferencesFile(appContext, StoredProviderSettings.FILE_NAME),
        secretBox = KeystoreSecretBox(),
        secretFields = secretFields,
    )

    override val setupState: SetupState = StoredSetupState(SharedPreferencesFile(appContext, StoredSetupState.FILE_NAME))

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

    override val providerManager: ProviderManager = ProviderManager(
        providers = providers,
        settings = providerSettings,
        cache = providerCache,
        json = json,
        language = appLanguage::content,
        onTiming = { operation, providerId, elapsed -> Log.d(TIMING_TAG, "$operation $providerId ${elapsed}ms") },
    )

    override val library = LibraryRepository(database.libraryDao(), json)

    override val notices = NoticeCenter()

    override val downloads = DownloadRepository(
        dao = DarkFlixDownloadDatabase.create(appContext).downloadDao(),
        json = json,
        streamProbe = com.darkflix.tv.download.HttpStreamProbe(httpClient, timeoutMillis = 4_500L),
        skipTimesSource = com.darkflix.tv.download.AniSkipClient(httpClient, json),
        providerManager = providerManager,
        embedCaptureBridge = com.darkflix.tv.download.WebViewEmbedCaptureBridge(appContext, httpClient),
    )

    /** Media3 download stack; its cache is shared with the player for offline playback. */
    internal val downloadEngine = Media3DownloadEngine(
        appContext = appContext,
        repository = downloads,
        applicationScope = applicationScope,
        httpClient = httpClient,
        onSubtitlesMissing = { notices.show(AppStrings.get(Texts.download_subtitles_missing)) },
        json = json,
    )

    internal val downloadCache: Media3Cache get() = downloadEngine.cache

    init {
        downloads.attachEngine(downloadEngine)
    }

    override val downloadLanguage = DownloadLanguagePreference(
        SharedPreferencesFile(appContext, DownloadLanguagePreference.FILE_NAME),
    )

    override val playerPreferences = PlayerPreferences(SharedPreferencesFile(appContext, PlayerPreferences.FILE_NAME))

    override fun isOnline(): Boolean = hasNetwork(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)

    override fun isNetworkValidated(): Boolean = hasNetwork(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private fun hasNetwork(capability: Int): Boolean {
        val connectivity = appContext.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)?.hasCapability(capability) == true
    }

    override val sourceMemory: com.darkflix.tv.playback.SourceMemory =
        com.darkflix.tv.playback.StoredSourceMemory(
            SharedPreferencesFile(appContext, com.darkflix.tv.playback.StoredSourceMemory.FILE_NAME),
        )

    internal val appUpdates = AppUpdateManager(
        context = appContext,
        httpClient = httpClient,
        applicationScope = applicationScope,
        currentVersionCode = BuildConfig.VERSION_CODE,
    )

    override val playbackSessions = com.darkflix.tv.playback.PlaybackSessionStore()

    companion object {
        /** Key of the optional build-time secrets map; the TMDB token is no longer built in, so it is normally absent. */
        private const val HTTP_CACHE_BYTES = 50L * 1024 * 1024
        private const val USER_AGENT = "DarkFlixTV/0.2 (Android TV)"
        /** Logcat tag of the timing lines (operation, provider, milliseconds; never a URL or a title). */
        const val TIMING_TAG = "DarkFlixTiming"
    }
}

class DarkFlixApplication : Application(), ImageLoaderFactory {
    lateinit var container: AndroidAppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val startedAt = SystemClock.elapsedRealtime()
        AppLog.install(LogcatSink)
        container = AndroidAppContainer(this)
        container.appUpdates.start()
        Log.d(AndroidAppContainer.TIMING_TAG, "container ${SystemClock.elapsedRealtime() - startedAt}ms")
    }

    /**
     * One image loader for the whole app: a larger memory cache (posters come back when scrolling a row
     * back), a 150 MB disk cache so artwork survives restarts, and no fade (it re-draws every frame on a TV).
     */
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .memoryCache { MemoryCache.Builder(this).maxSizePercent(0.30).build() }
        .diskCache { DiskCache.Builder().directory(File(cacheDir, "images")).maxSizeBytes(150L * 1024 * 1024).build() }
        // TMDB artwork URLs never change content, so cached files are served without revalidation.
        .respectCacheHeaders(false)
        .crossfade(false)
        .build()
}

private object LogcatSink : AppLog.Sink {
    override fun info(tag: String, message: String) {
        Log.i(tag, message)
    }

    override fun warn(tag: String, message: String) {
        Log.w(tag, message)
    }
}

/** The app container, from any composable. */
@Composable
fun appContainer(): AndroidAppContainer = (LocalContext.current.applicationContext as DarkFlixApplication).container
