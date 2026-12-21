package com.darkflix.tv.ui.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaSession
import com.darkflix.tv.playback.Media3Tracks
import com.darkflix.tv.playback.VideoEnhancementCapability
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.playback.VideoEnhancementCapability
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

    override fun createPlayer(): ExoPlayer = ExoPlayer.Builder(appContext).build()

    override fun supportsVideoEffects(): Boolean = VideoEnhancementCapability.isSupported(appContext)

    override fun createMediaSource(source: StreamSource, client: OkHttpClient): MediaSource {
        val dataSourceFactory = OkHttpDataSource.Factory(client)
            .setDefaultRequestProperties(source.headers)
        val subtitles = StreamMedia.playableSubtitles(source).mapIndexed { index, track ->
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
}
