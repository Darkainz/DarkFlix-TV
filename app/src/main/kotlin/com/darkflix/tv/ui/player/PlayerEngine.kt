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
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.darkflix.tv.playback.ConnectionSpeed
import com.darkflix.tv.playback.ImageFramingRemover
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

/**
 * What [PlayerViewModel] needs from Media3 to play a stream: the player, the media source of a
 * [StreamSource] and the system media session. A seam so the view model's lifecycle (attach, detach,
 * hand-over to another screen) is unit tested on the JVM with a fake instead of a real ExoPlayer.
 */
internal interface PlayerEngine {
    fun createPlayer(): ExoPlayer

    fun supportsVideoEffects(): Boolean = false

    /** Media source of [source], fetched through [client] with the source's own HTTP headers. */
    fun createMediaSource(source: StreamSource, client: OkHttpClient): MediaSource

    /** A media session for [player] with a unique [id]; null when the platform refuses one. */
    fun createMediaSession(player: ExoPlayer, id: String): MediaSession?
}

/** The real engine: ExoPlayer through OkHttp, with external subtitles. */
@OptIn(UnstableApi::class)
internal class Media3PlayerEngine(private val appContext: Context) : PlayerEngine {

    override fun createPlayer(): ExoPlayer = ExoPlayer.Builder(appContext)
        .setBandwidthMeter(sharedMeter(appContext))
        .setTrackSelector(DefaultTrackSelector(appContext, adaptiveSelection()))
        .build()

    override fun supportsVideoEffects(): Boolean = VideoEnhancementCapability.isSupported(appContext)

    override fun createMediaSource(source: StreamSource, client: OkHttpClient): MediaSource {
        val httpFactory = OkHttpDataSource.Factory(VidzyToken.client(client, source.url))
            .setDefaultRequestProperties(source.headers)
        // HLS segments stored inside image files carry marker blocks Media3 cannot parse: they are left out.
        val videoFactory: DataSource.Factory = if (source.kind == StreamKind.HLS) {
            DataSource.Factory { ImageUnframingDataSource(httpFactory.createDataSource()) }
        } else {
            httpFactory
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
 * [upstream], except that a subtitle file its server refuses reads as an empty one: Media3 would otherwise
 * stop the whole video for it. [subtitleTypes] gives the MIME type of each subtitle file.
 */
@OptIn(UnstableApi::class)
private class OptionalSubtitleDataSource(
    private val upstream: DataSource,
    private val subtitleTypes: Map<Uri, String>,
) : DataSource by upstream {
    private var empty: ByteArrayDataSource? = null

    override fun open(dataSpec: DataSpec): Long = try {
        upstream.open(dataSpec)
    } catch (refused: HttpDataSource.InvalidResponseCodeException) {
        val type = subtitleTypes[dataSpec.uri] ?: throw refused
        Log.w("DarkFlixPlayer", "Subtitles left out: http=${refused.responseCode}; host=${dataSpec.uri.host}")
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

/**
 * [upstream] with image marker blocks left out (see [ImageFramingRemover]). The first block is read on
 * open, so the length reported is the one handed out: Media3 plans its byte ranges from it.
 */
@OptIn(UnstableApi::class)
private class ImageUnframingDataSource(private val upstream: DataSource) : DataSource {
    private var remover: ImageFramingRemover? = null

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri.toString()
        // Media3 resumes a segment cut short from where it got to, counted in the bytes handed out: that
        // place is moved back into the framed response, at the start of its block.
        resumeOf(uri, dataSpec.position)?.let { range -> return openResumed(dataSpec, range) }
        val length = upstream.open(dataSpec)
        val opened = ImageFramingRemover(upstream::read)
        remover = opened
        if (!opened.isFramed()) return length
        remember(FramedRange(uri, dataSpec.position, length))
        return if (length == C.LENGTH_UNSET.toLong()) length else ImageFramingRemover.unframedLength(length)
    }

    private fun openResumed(dataSpec: DataSpec, range: FramedRange): Long {
        val done = dataSpec.position - range.start
        val blockStart = ImageFramingRemover.framedOffset(done - done % ImageFramingRemover.CHUNK)
        val unset = C.LENGTH_UNSET.toLong()
        val rawLength = if (range.rawLength == unset) unset else range.rawLength - blockStart
        upstream.open(dataSpec.buildUpon().setPosition(range.start + blockStart).setLength(rawLength).build())
        val opened = ImageFramingRemover(upstream::read, knownFramed = true)
        remover = opened
        var skip = (done % ImageFramingRemover.CHUNK).toInt()
        val scratch = ByteArray(minOf(skip, 16_384).coerceAtLeast(1))
        while (skip > 0) {
            val read = opened.read(scratch, 0, minOf(skip, scratch.size))
            if (read == ImageFramingRemover.END) break
            skip -= read
        }
        return if (range.rawLength == unset) unset else ImageFramingRemover.unframedLength(range.rawLength) - done
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val read = checkNotNull(remover) { "Not opened" }.read(buffer, offset, length)
        return if (read == ImageFramingRemover.END) C.RESULT_END_OF_INPUT else read
    }

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        remover = null
        upstream.close()
    }

    /** A framed response already opened: [start] and [rawLength] as asked of the server. */
    private data class FramedRange(val uri: String, val start: Long, val rawLength: Long)

    private companion object {
        /** The last framed responses opened; a resume always follows its own segment closely. */
        private val ranges = ArrayDeque<FramedRange>()
        private const val KEPT_RANGES = 64

        fun remember(range: FramedRange) = synchronized(ranges) {
            ranges.remove(range)
            ranges.addLast(range)
            while (ranges.size > KEPT_RANGES) ranges.removeFirst()
        }

        /** The framed response [position] is a resume inside, counted in bytes handed out. */
        fun resumeOf(uri: String, position: Long): FramedRange? = synchronized(ranges) {
            ranges.lastOrNull { range ->
                range.uri == uri && position > range.start &&
                    (range.rawLength == C.LENGTH_UNSET.toLong() ||
                        position < range.start + ImageFramingRemover.unframedLength(range.rawLength))
            }
        }
    }
}
