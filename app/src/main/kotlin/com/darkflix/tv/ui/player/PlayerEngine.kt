package com.darkflix.tv.ui.player

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.darkflix.tv.playback.ConnectionSpeed
import com.darkflix.tv.playback.ImageUnframingDataSource
import com.darkflix.tv.playback.StreamCookies
import com.darkflix.tv.playback.VidzyToken
import com.darkflix.tv.provider.StreamKind
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.session.MediaSession
import com.darkflix.tv.playback.Media3Tracks
import com.darkflix.tv.playback.VideoEnhancementCapability
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.provider.StreamSource
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * What [PlayerViewModel] needs from Media3 to play a stream: the player, the media source of a
 * [StreamSource] and the system media session. A seam so the view model's lifecycle (attach, detach,
 * hand-over to another screen) is unit tested on the JVM with a fake instead of a real ExoPlayer.
 */
internal interface PlayerEngine {
    fun createPlayer(): ExoPlayer

    fun supportsVideoEffects(): Boolean = false

    /**
     * Media source of [source], fetched through [client] with the source's own HTTP headers.
     * [offline] plays a completed download.
     */
    fun createMediaSource(source: StreamSource, client: OkHttpClient, offline: Boolean = false): MediaSource

    /** A media session for [player] with a unique [id]; null when the platform refuses one. */
    fun createMediaSession(player: ExoPlayer, id: String): MediaSession?
}

/**
 * The real engine: ExoPlayer through OkHttp, with external subtitles. A completed download is read from
 * [downloadCache], so it plays without a network. Online playback never reads it: a stored manifest only
 * lists the quality that was downloaded, even of a download that failed halfway.
 */
@OptIn(UnstableApi::class)
internal class Media3PlayerEngine(
    private val appContext: Context,
    private val downloadCache: Cache? = null,
) : PlayerEngine {

    override fun createPlayer(): ExoPlayer = ExoPlayer.Builder(appContext)
        .setBandwidthMeter(sharedMeter(appContext))
        .setTrackSelector(DefaultTrackSelector(appContext, adaptiveSelection()))
        .build()

    override fun supportsVideoEffects(): Boolean = VideoEnhancementCapability.isSupported(appContext)

    override fun createMediaSource(source: StreamSource, client: OkHttpClient, offline: Boolean): MediaSource {
        val streamClient = StreamCookies.client(client, source.url, source.headers)
        val httpFactory = OkHttpDataSource.Factory(VidzyToken.client(streamClient, source.url))
            .setDefaultRequestProperties(source.headers)
        // HLS segments stored inside image files carry marker blocks Media3 cannot parse: they are left out.
        val upstreamFactory: DataSource.Factory = if (source.kind == StreamKind.HLS) {
            DataSource.Factory { ImageUnframingDataSource(httpFactory.createDataSource()) }
        } else {
            httpFactory
        }
        // A downloaded stream is in the shared cache, keyed by its URI: read it from there.
        val cache = downloadCache.takeIf { offline }
        val videoFactory: DataSource.Factory = if (cache != null) {
            CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setCacheWriteDataSinkFactory(null)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        } else {
            upstreamFactory
        }
        val subtitleTracks = StreamMedia.playableSubtitles(source)
        val subtitleTypes = subtitleTracks.associate { Uri.parse(it.url) to StreamMedia.subtitleMimeType(it) }
        val dataSourceFactory: DataSource.Factory = if (subtitleTypes.isEmpty()) {
            videoFactory
        } else {
            DataSource.Factory { OptionalSubtitleDataSource(videoFactory.createDataSource(), subtitleTypes) }
        }
        val subtitles = subtitleTracks.mapIndexed { index, track ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(track.url))
                .setId("${Media3Tracks.EXTERNAL_SUBTITLE_ID_PREFIX}$index")
                .setMimeType(StreamMedia.subtitleMimeType(track))
                .setLanguage(track.language.takeIf { it.isNotBlank() })
                .setLabel(track.label.takeIf { it.isNotBlank() })
                .build()
        }
        val item = MediaItem.Builder()
            .setUri(source.url)
            .setMimeType(StreamMedia.mimeTypeFor(source.kind))
            .setSubtitleConfigurations(subtitles)
            .build()
        return DefaultMediaSourceFactory(dataSourceFactory).createMediaSource(item)
    }

    override fun createMediaSession(player: ExoPlayer, id: String): MediaSession? =
        runCatching { MediaSession.Builder(appContext, player).setId(id).build() }.getOrNull()

    private companion object {
        const val SPEED_PREFS = "darkflix_connection"
        const val KEY_SPEED = "speed_bps"
        private var meter: DefaultBandwidthMeter? = null

        /** Media3's own choice of quality, less wary of the speed (see [ConnectionSpeed.BANDWIDTH_FRACTION]). */
        fun adaptiveSelection() = AdaptiveTrackSelection.Factory(
            AdaptiveTrackSelection.DEFAULT_MIN_DURATION_FOR_QUALITY_INCREASE_MS,
            AdaptiveTrackSelection.DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS,
            AdaptiveTrackSelection.DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS,
            ConnectionSpeed.BANDWIDTH_FRACTION,
        )

        /** One meter for every player, as Media3 does by default, but starting from the speed last measured. */
        @Synchronized
        fun sharedMeter(context: Context): DefaultBandwidthMeter = meter ?: run {
            val prefs = context.getSharedPreferences(SPEED_PREFS, Context.MODE_PRIVATE)
            val speed = ConnectionSpeed(
                load = { prefs.getLong(KEY_SPEED, 0L) },
                save = { prefs.edit().putLong(KEY_SPEED, it).apply() },
            )
            DefaultBandwidthMeter.Builder(context)
                .apply { speed.initial()?.let { setInitialBitrateEstimate(it) } }
                .build()
                .also { created ->
                    created.addEventListener(Handler(Looper.getMainLooper())) { _, bytes, estimate ->
                        speed.onMeasured(bytes, estimate)
                    }
                    meter = created
                }
        }
    }
}

/**
 * [upstream], except that a subtitle file its server refuses or cannot be reached for reads as an
 * empty one: Media3 would otherwise stop the whole video for it (including offline playback of a
 * downloaded stream whose subtitle file could not be kept). [subtitleTypes] gives the MIME
 * type of each subtitle file.
 */
@OptIn(UnstableApi::class)
private class OptionalSubtitleDataSource(
    private val upstream: DataSource,
    private val subtitleTypes: Map<Uri, String>,
) : DataSource by upstream {
    private var empty: ByteArrayDataSource? = null

    override fun open(dataSpec: DataSpec): Long = try {
        upstream.open(dataSpec)
    } catch (error: IOException) {
        val type = subtitleTypes[dataSpec.uri] ?: throw error
        Log.w("DarkFlixPlayer", "Subtitles left out: ${error.javaClass.simpleName}; host=${dataSpec.uri.host}")
        runCatching { upstream.close() }
        val source = ByteArrayDataSource(StreamMedia.emptySubtitles(type).toByteArray())
        empty = source
        source.open(dataSpec.buildUpon().setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        (empty ?: upstream).read(buffer, offset, length)

    override fun getUri(): Uri? = (empty ?: upstream).uri

    // Java default method: delegation does not forward it.
    override fun getResponseHeaders(): Map<String, List<String>> = (empty ?: upstream).responseHeaders

    override fun close() {
        val source = empty
        empty = null
        if (source != null) source.close() else upstream.close()
    }
}
