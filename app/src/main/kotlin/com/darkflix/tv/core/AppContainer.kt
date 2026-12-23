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
import com.darkflix.tv.data.local.RoomCacheStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderRegistry
import com.darkflix.tv.provider.ProviderSecretFields
import com.darkflix.tv.provider.SharedPreferencesProviderSettings
import com.darkflix.tv.provider.TwoLevelProviderCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import okhttp3.Cache
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Manual dependency container: every long-lived object is built once here.
 * Screens get it through [appContainer]; nothing below the UI layer creates its own singletons.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    /** Interface and metadata language; installed first so every later object can read localized text. */
    val appLanguage: AppLanguageStore = AppLanguageStore(appContext).also(AppStrings::install)

    /** For work that must outlive a screen (saving progress when the player closes). */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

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
    val httpClient: OkHttpClient = OkHttpClient.Builder()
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
    val providerSettings = SharedPreferencesProviderSettings(appContext, secretFields)

    /** First-launch set-up progress (TMDB token screen). */
    val setupState: SetupState = SharedPreferencesSetupState(appContext)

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

    val providerManager: ProviderManager = ProviderManager(
        providers = providers,
        settings = providerSettings,
        cache = providerCache,
        json = json,
        language = appLanguage::content,
        onTiming = { operation, providerId, elapsed -> Log.d(TIMING_TAG, "$operation $providerId ${elapsed}ms") },
    )

    val library = LibraryRepository(database.libraryDao(), json)

    val playerPreferences = PlayerPreferences(appContext)

    /** Whether there is a network that offers Internet access; true when that cannot be told. */
    fun isOnline(): Boolean = hasNetwork(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)

    /**
     * Whether Android has checked that this network reaches the Internet. Filtered networks may never pass
     * that check while streams work, so this only decides whether a failure is held against a source.
     */
    fun isNetworkValidated(): Boolean = hasNetwork(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)

    private fun hasNetwork(capability: Int): Boolean {
        val connectivity = appContext.getSystemService(android.net.ConnectivityManager::class.java) ?: return true
        val network = connectivity.activeNetwork ?: return false
        return connectivity.getNetworkCapabilities(network)?.hasCapability(capability) == true
    }

    /** Which sources played or failed to start, for the order of the list and "Lecture auto". */
    val sourceMemory: com.darkflix.tv.playback.SourceMemory =
        com.darkflix.tv.playback.SharedPreferencesSourceMemory(appContext)

    internal val appUpdates = AppUpdateManager(
        context = appContext,
        httpClient = httpClient,
        applicationScope = applicationScope,
        currentVersionCode = BuildConfig.VERSION_CODE,
    )

    val playbackSessions = com.darkflix.tv.playback.PlaybackSessionStore()

    companion object {
        /** Key of the optional build-time secrets map; the TMDB token is no longer built in, so it is normally absent. */
        private const val HTTP_CACHE_BYTES = 50L * 1024 * 1024
        private const val USER_AGENT = "DarkFlixTV/0.2 (Android TV)"
        /** Logcat tag of the timing lines (operation, provider, milliseconds; never a URL or a title). */
        const val TIMING_TAG = "DarkFlixTiming"
    }
}

class DarkFlixApplication : Application(), ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val startedAt = SystemClock.elapsedRealtime()
        container = AppContainer(this)
        container.appUpdates.start()
        Log.d(AppContainer.TIMING_TAG, "container ${SystemClock.elapsedRealtime() - startedAt}ms")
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

/** The app container, from any composable. */
@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as DarkFlixApplication).container
