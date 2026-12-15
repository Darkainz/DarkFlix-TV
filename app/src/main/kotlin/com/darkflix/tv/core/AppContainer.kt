package com.darkflix.tv.core

import android.app.Application
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.darkflix.tv.BuildConfig
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.data.local.DarkFlixCacheDatabase
import com.darkflix.tv.data.local.DarkFlixDatabase
import com.darkflix.tv.data.local.RoomCacheStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.provider.ProviderContext
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderRegistry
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

    val providerSettings = SharedPreferencesProviderSettings(appContext)

    val providerManager: ProviderManager = ProviderManager(
        providers = ProviderRegistry.create(
            ProviderContext(
                httpClient = httpClient,
                json = json,
                cache = providerCache,
                settings = providerSettings,
                buildSecrets = mapOf(TMDB_TOKEN_SECRET to BuildConfig.TMDB_READ_ACCESS_TOKEN),
            ),
        ),
        settings = providerSettings,
        cache = providerCache,
        json = json,
    )

    val library = LibraryRepository(database.libraryDao(), json)

    val playerPreferences = PlayerPreferences(appContext)

    val playbackSessions = com.darkflix.tv.playback.PlaybackSessionStore()

    companion object {
        const val TMDB_TOKEN_SECRET = "tmdb.readAccessToken"
        private const val HTTP_CACHE_BYTES = 50L * 1024 * 1024
        private const val USER_AGENT = "DarkFlixTV/0.2 (Android TV)"
    }
}

class DarkFlixApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** The app container, from any composable. */
@Composable
fun appContainer(): AppContainer = (LocalContext.current.applicationContext as DarkFlixApplication).container
