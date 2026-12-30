package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.session.MediaSession
import com.darkflix.tv.core.AndroidAppContainer
import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.playback.Media3Tracks
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.TrackInfo
import com.darkflix.tv.playback.TrackKey
import com.darkflix.tv.playback.TrackKind
import com.darkflix.tv.playback.TrackOptions
import com.darkflix.tv.playback.TrackPreferencePlan
import com.darkflix.tv.playback.UnsharpMaskEffect
import com.darkflix.tv.playback.VideoEnhancement
import com.darkflix.tv.playback.VideoEnhancementPerformanceMonitor
import com.darkflix.tv.playback.VideoEnhancementPolicy
import com.darkflix.tv.playback.VideoPictureAdjustment
import com.darkflix.tv.playback.VideoPictureMode
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.VideoPictureProfiles
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit

/**
 * Plays a session with ExoPlayer: the Android side of [PlaybackController], with the tracks, the video
 * effects and the system media session.
 */
@OptIn(UnstableApi::class)
class PlayerViewModel internal constructor(
    private val engine: PlayerEngine,
    private val sessionKey: String,
    sessions: PlaybackSessionStore,
    providerManager: ProviderManager,
    library: LibraryRepository,
    preferences: PlayerPreferences,
    httpClient: OkHttpClient,
    applicationScope: CoroutineScope,
    onEpisodeChanged: ((String, String?) -> Unit)? = null,
    clock: () -> Long = System::currentTimeMillis,
    sourceMemory: SourceMemory = SourceMemory.None,
    isOnline: () -> Boolean = { true },
    isValidated: () -> Boolean = isOnline,
    downloads: DownloadRepository = DownloadRepository.unavailable(),
) : PlaybackController(
    sessionKey, sessions, providerManager, library, preferences, applicationScope,
    onEpisodeChanged, clock, sourceMemory, isOnline, isValidated, downloads,
) {

    /**
     * Media requests share the app pool but not its 50 MB disk cache (video segments would evict
     * metadata), and have no call timeout: a progressive download legitimately lasts the whole film.
     */
    private val streamClient: OkHttpClient = httpClient.newBuilder()
        .cache(null)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val _player = MutableStateFlow<ExoPlayer?>(null)

    /** The current ExoPlayer, for the PlayerView; null while detached or for web embeds. */
    val player: StateFlow<ExoPlayer?> = _player.asStateFlow()

    private var mediaSession: MediaSession? = null
    private var enhancementFormat: Format? = null
    private var enhancementSuspended = false
    private var enhancementPipelineConfigured = false
    private var enhancementGate: AtomicBoolean? = null
    private var pictureGate: AtomicBoolean? = null
    private var pictureAdjustment = AtomicReference(VideoPictureAdjustment())
    private val enhancementPerformanceMonitor = VideoEnhancementPerformanceMonitor()
    private var observedEnhancementMode = preferences.settings.value.videoEnhancement
    private var observedPictureMode = preferences.settings.value.videoPictureMode
    private var playerListener: Player.Listener? = null
    private var playerAnalyticsListener: AnalyticsListener? = null

    init {
        viewModelScope.launch {
            preferences.settings.collect { settings ->
                val modeChanged = settings.videoEnhancement != observedEnhancementMode ||
                    settings.videoPictureMode != observedPictureMode
                observedEnhancementMode = settings.videoEnhancement
                observedPictureMode = settings.videoPictureMode
                if (modeChanged) {
                    enhancementSuspended = false
                    enhancementPerformanceMonitor.reset()
                }
                updateVideoEnhancement()
            }
        }
    }

    /**
     * D-pad seek: [direction] is the sign of the move, [repeatCount] the key-repeat count (a held key
     * goes further, see [seekTarget]) and [baseStepMs] the length of one step.
     */
    fun seekStep(direction: Int, repeatCount: Int, baseStepMs: Long = DEFAULT_SEEK_STEP_MS) {
        val player = _player.value ?: return
        viewerSeek(seekTarget(player.currentPosition, player.duration, direction, repeatCount, baseStepMs))
    }

    // ------------------------------------------------------------ tracks

    fun selectQuality(height: Int?) {
        val player = _player.value ?: return
        val params = if (height == null) {
            Media3Tracks.withAutoQuality(player.trackSelectionParameters)
        } else {
            Media3Tracks.withVideoHeight(player.trackSelectionParameters, player.currentTracks, height)
        }
        if (params == null) {
            showNotice(AppStrings.get(Texts.player_resolution_gone))
            return
        }
        player.trackSelectionParameters = params
        preferences.update { it.copy(maxVideoHeight = height) }
        _state.update { it.copy(selectedQuality = height) }
    }

    fun selectAudio(key: TrackKey) {
        val player = _player.value ?: return
        val params = Media3Tracks.withTrack(player.trackSelectionParameters, player.currentTracks, TrackKind.AUDIO, key)
        if (params == null) {
            showNotice(AppStrings.get(Texts.player_audio_gone))
            return
        }
        player.trackSelectionParameters = params
        val language = _state.value.audioOptions.firstOrNull { it.key == key }?.language
        if (language != null) preferences.update { it.copy(preferredAudioLanguage = language) }
    }

    /** [key] null disables subtitles ("Désactivés"). */
    fun selectSubtitle(key: TrackKey?) {
        val player = _player.value ?: return
        if (key == null) {
            player.trackSelectionParameters = Media3Tracks.withSubtitlesDisabled(player.trackSelectionParameters)
            preferences.update { it.copy(subtitlesEnabled = false) }
            return
        }
        val params = Media3Tracks.withTrack(player.trackSelectionParameters, player.currentTracks, TrackKind.TEXT, key)
        if (params == null) {
            showNotice(AppStrings.get(Texts.player_subtitles_gone))
            return
        }
        player.trackSelectionParameters = params
        val language = _state.value.subtitleOptions.firstOrNull { it.key == key }?.language
        preferences.update { it.copy(subtitlesEnabled = true, preferredSubtitleLanguage = language ?: it.preferredSubtitleLanguage) }
    }

    // ------------------------------------------------------------ the native player

    override val nativePositionMs: Long? get() = _player.value?.currentPosition
    override val nativeDurationMs: Long? get() = _player.value?.duration
    override val nativePlaying: Boolean? get() = _player.value?.isPlaying
    override val nativePlayWhenReady: Boolean? get() = _player.value?.playWhenReady
    override val nativeEnded: Boolean get() = _player.value?.playbackState == Player.STATE_ENDED
    override val nativeIdle: Boolean get() = _player.value?.playbackState == Player.STATE_IDLE

    override fun playNative() {
        _player.value?.play()
    }

    override fun pauseNative() {
        _player.value?.pause()
    }

    override fun seekNative(positionMs: Long) {
        _player.value?.seekTo(positionMs)
    }

    override fun setNativeMuted(muted: Boolean) {
        _player.value?.volume = if (muted) 0f else 1f
    }

    override fun setNativeSpeed(speed: Float) {
        _player.value?.playbackParameters = PlaybackParameters(speed)
    }

    override fun onLoadStarting() {
        enhancementGate?.set(false)
        pictureGate?.set(false)
        enhancementFormat = null
        enhancementSuspended = false
        enhancementPerformanceMonitor.reset()
    }

    override fun startNative(source: StreamSource, positionMs: Long, playNow: Boolean, anyQuality: Boolean) {
        var player = ensurePlayer()
        if (
            !enhancementPipelineConfigured &&
            (preferences.settings.value.videoEnhancement != VideoEnhancement.OFF ||
                preferences.settings.value.videoPictureMode != VideoPictureMode.OFF) &&
            engine.supportsVideoEffects() &&
            (preferences.settings.value.videoEnhancement != VideoEnhancement.AUTO ||
                !preferences.automaticEnhancementSuppressed ||
                preferences.settings.value.videoPictureMode != VideoPictureMode.OFF) &&
            player.mediaItemCount == 0
        ) {
            if (!configureVideoEnhancement(player)) {
                releasePlayer()
                player = ensurePlayer()
            }
        }
        player.trackSelectionParameters = Media3Tracks.withPlan(
            player.trackSelectionParameters,
            TrackPreferencePlan.from(preferences.settings.value).let { if (anyQuality) it.copy(maxVideoHeight = null) else it },
        )
        player.playbackParameters = PlaybackParameters(state.value.speed)
        val offline = state.value.request?.offline == true
        player.setMediaSource(engine.createMediaSource(source, streamClient, offline), positionMs)
        player.prepare()
        player.playWhenReady = playNow
    }

    /** The best picture on offer, not the one playing: it may still be on its first variant, or capped. */
    override fun nativeBestHeight(): Int? {
        val player = _player.value ?: return null
        return Media3Tracks.bestVideoHeight(player.currentTracks).takeIf { it > 0 }
            ?: player.videoFormat?.let { SourceRanking.pictureHeight(it.width, it.height) }
    }

    private fun ensurePlayer(): ExoPlayer {
        _player.value?.let { return it }
        val player = engine.createPlayer()
        player.volume = if (_state.value.isMuted) 0f else 1f
        playerListenerFor(player).also {
            playerListener = it
            player.addListener(it)
        }
        analyticsListenerFor(player).also {
            playerAnalyticsListener = it
            player.addAnalyticsListener(it)
        }
        mediaSession = engine.createMediaSession(player, "darkflix-${sessionKey}-${System.identityHashCode(player)}")
        _player.value = player
        return player
    }

    override fun releaseNative() {
        mediaSession?.release()
        mediaSession = null
        _player.value?.let { player ->
            playerListener?.let(player::removeListener)
            playerAnalyticsListener?.let(player::removeAnalyticsListener)
            player.release()
        }
        _player.value = null
        playerListener = null
        enhancementFormat = null
        enhancementPipelineConfigured = false
        enhancementGate = null
        pictureGate = null
        pictureAdjustment = AtomicReference(VideoPictureAdjustment())
        enhancementPerformanceMonitor.reset()
        _state.update {
            it.copy(
                activeVideoEnhancement = VideoEnhancement.OFF,
                activeVideoPicture = VideoPictureMode.OFF,
            )
        }
        playerAnalyticsListener = null
    }

    private fun playerListenerFor(owner: ExoPlayer) = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (_player.value !== owner) return
            onNativeState(
                buffering = playbackState == Player.STATE_BUFFERING,
                idle = playbackState == Player.STATE_IDLE,
                ended = playbackState == Player.STATE_ENDED,
                ready = playbackState == Player.STATE_READY,
                durationMs = owner.duration,
            )
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (_player.value !== owner) return
            onNativePlayingChanged(
                isPlaying,
                pausedByViewer = !isPlaying && owner.playbackState == Player.STATE_READY && !owner.playWhenReady,
            )
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (_player.value !== owner) return
            onTracks(Media3Tracks.describe(tracks))
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (_player.value !== owner) return
            if (videoSize.height > 0) _state.update { it.copy(videoHeight = videoSize.height) }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            if (_player.value !== owner) return
            _state.update { it.copy(speed = playbackParameters.speed) }
        }

        override fun onPlayerError(error: PlaybackException) {
            if (_player.value !== owner) return
            val position = owner.currentPosition
            rememberPosition(position)
            val causeTypes = generateSequence(error.cause) { it.cause }
                .take(MAX_LOGGED_CAUSES)
                .joinToString("->") { it::class.java.simpleName.ifBlank { it::class.java.name } }
                .ifBlank { "none" }
            val refusal = httpRefusal(error)
            val format = enhancementFormat
            Log.w(
                TAG,
                "Playback error code=${error.errorCodeName}; source=${_state.value.request?.source?.kind}; " +
                    "enhancementMode=${preferences.settings.value.videoEnhancement}; " +
                    "effectConfigured=$enhancementPipelineConfigured; " +
                    "format=${format?.width ?: -1}x${format?.height ?: -1}; " +
                    "transfer=${format?.colorInfo?.colorTransfer ?: "unknown"}; " +
                    "positionMs=$position; http=${refusal?.responseCode ?: "none"}; " +
                    "refused=${refusal?.let(::refusedResource) ?: "none"}; causes=$causeTypes",
            )
            if (
                enhancementPipelineConfigured &&
                (
                    error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED ||
                        error.errorCode == PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSOR_INIT_FAILED
                    )
            ) {
                enhancementSuspended = true
                enhancementPerformanceMonitor.reset()
                if (preferences.settings.value.videoEnhancement == VideoEnhancement.AUTO) {
                    preferences.suppressAutomaticEnhancement()
                }
                Log.w(TAG, "Experimental video processing failed; retrying without the effect (${error.errorCodeName})")
                showNotice(AppStrings.get(Texts.player_effect_unavailable_resume))
                restartNativePlayer(withEnhancement = false)
                return
            }
            onNativeFailure(error.errorCode, refusal?.responseCode)
        }
    }

    private fun httpRefusal(error: PlaybackException): HttpDataSource.InvalidResponseCodeException? =
        generateSequence<Throwable>(error.cause) { it.cause }
            .take(MAX_LOGGED_CAUSES)
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()

    /** Host and file type only: the full address carries the viewer's token. */
    private fun refusedResource(refusal: HttpDataSource.InvalidResponseCodeException): String {
        val uri = refusal.dataSpec.uri
        return "${uri.host}/*.${uri.lastPathSegment.orEmpty().substringAfterLast('.', "")}"
    }

    private fun analyticsListenerFor(owner: ExoPlayer) = object : AnalyticsListener {
        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: DecoderReuseEvaluation?,
        ) {
            if (_player.value !== owner) return
            enhancementFormat = format
            Log.i(
                TAG,
                "Video input ${format.width}x${format.height}; transfer=${format.colorInfo?.colorTransfer ?: "unknown"}",
            )
            if (
                enhancementPipelineConfigured &&
                !VideoEnhancementPolicy.isKnownSdr(VideoEnhancementPolicy.colorTransferOf(format))
            ) {
                Log.i(TAG, "Experimental processing disabled for non-SDR or unknown video")
                enhancementGate?.set(false)
                pictureGate?.set(false)
            }
            updateVideoEnhancement()
        }

        override fun onDroppedVideoFrames(
            eventTime: AnalyticsListener.EventTime,
            droppedFrames: Int,
            elapsedMs: Long,
        ) {
            if (enhancementPipelineConfigured && droppedFrames > 0) {
                Log.w(TAG, "Video pipeline dropped $droppedFrames frames in ${elapsedMs}ms")
            }
            if (
                _player.value !== owner ||
                !enhancementPipelineConfigured ||
                (enhancementGate?.get() != true && pictureGate?.get() != true) ||
                !enhancementPerformanceMonitor.record(droppedFrames, elapsedMs)
            ) {
                return
            }
            val mode = preferences.settings.value.videoEnhancement
            enhancementSuspended = true
            enhancementPerformanceMonitor.reset()
            // Dropped frames can come from a slow stream or a busy moment, not only from the device: the
            // suspension lasts for this playback, whereas a processing error (above) is remembered for AUTO.
            setEnhancementActive(false, false)
            Log.w(TAG, "Video processing suspended after repeated dropped frames while active; mode=$mode")
            showNotice(AppStrings.get(Texts.player_enhancement_paused))
            viewModelScope.launch {
                if (_player.value === owner && enhancementPipelineConfigured) {
                    restartNativePlayer(withEnhancement = false)
                }
            }
        }
    }

    private fun updateVideoEnhancement() {
        val player = _player.value ?: return
        val settings = preferences.settings.value
        val deviceSupported = engine.supportsVideoEffects()
        val enabled = VideoEnhancementPolicy.shouldApply(
            mode = settings.videoEnhancement,
            deviceSupported = deviceSupported,
            colorTransfer = VideoEnhancementPolicy.colorTransferOf(enhancementFormat),
            processingFailed = enhancementSuspended,
            autoSuppressed = preferences.automaticEnhancementSuppressed,
        )
        val pictureEnabled = VideoEnhancementPolicy.shouldApplyPicture(
            mode = settings.videoPictureMode,
            deviceSupported = deviceSupported,
            colorTransfer = VideoEnhancementPolicy.colorTransferOf(enhancementFormat),
            processingFailed = enhancementSuspended,
        )
        if ((enabled || pictureEnabled) && !enhancementPipelineConfigured) {
            restartNativePlayer(withEnhancement = true)
            return
        }
        if (
            enhancementPipelineConfigured &&
            settings.videoEnhancement == VideoEnhancement.OFF &&
            settings.videoPictureMode == VideoPictureMode.OFF &&
            !enhancementSuspended
        ) {
            restartNativePlayer(withEnhancement = false)
            return
        }
        setEnhancementActive(enabled, pictureEnabled)
    }

    private fun setEnhancementActive(enabled: Boolean, pictureEnabled: Boolean) {
        enhancementGate?.set(enabled)
        pictureGate?.set(pictureEnabled)
        val settings = preferences.settings.value
        pictureAdjustment.set(VideoPictureProfiles.adjustment(settings.videoPictureMode, settings.customVideoPicture))
        _state.update {
            it.copy(
                activeVideoEnhancement = if (enabled) {
                    settings.videoEnhancement
                } else {
                    VideoEnhancement.OFF
                },
                activeVideoPicture = if (pictureEnabled) settings.videoPictureMode else VideoPictureMode.OFF,
            )
        }
    }

    private fun configureVideoEnhancement(player: ExoPlayer): Boolean {
        val gate = AtomicBoolean(false)
        val colorGate = AtomicBoolean(false)
        val settings = preferences.settings.value
        val adjustment = AtomicReference(
            VideoPictureProfiles.adjustment(settings.videoPictureMode, settings.customVideoPicture),
        )
        return try {
            player.setVideoEffects(listOf(UnsharpMaskEffect(gate, adjustment, colorGate)))
            enhancementGate = gate
            pictureAdjustment = adjustment
            pictureGate = colorGate
            enhancementPipelineConfigured = true
            enhancementPerformanceMonitor.reset()
            true
        } catch (error: RuntimeException) {
            enhancementSuspended = true
            if (preferences.settings.value.videoEnhancement == VideoEnhancement.AUTO) {
                preferences.suppressAutomaticEnhancement()
            }
            Log.w(TAG, "Could not configure experimental video processing; continuing without it", error)
            showNotice(AppStrings.get(Texts.player_effect_unavailable))
            false
        }
    }

    /**
     * Rebuild the renderer pipeline so its effect list is present before Media3 enables the renderer.
     * Selection parameters, speed, position, and play intent are retained across the rebuild.
     */
    private fun restartNativePlayer(withEnhancement: Boolean) {
        val request = _state.value.request ?: return
        if (!attached || request.source.kind == StreamKind.WEB_EMBED) return
        val previous = _player.value
        val position = (previous?.currentPosition ?: lastPositionMs).coerceAtLeast(0L)
        val playWhenReady = previous?.playWhenReady ?: true
        val playbackParameters = previous?.playbackParameters ?: PlaybackParameters(_state.value.speed)
        val trackSelectionParameters = previous?.trackSelectionParameters
        lastPositionMs = position
        releasePlayer()
        enhancementFormat = null

        var player = ensurePlayer()
        if (withEnhancement && !configureVideoEnhancement(player)) {
            releasePlayer()
            player = ensurePlayer()
        }
        player.trackSelectionParameters = trackSelectionParameters
            ?: Media3Tracks.withPlan(
                player.trackSelectionParameters,
                TrackPreferencePlan.from(preferences.settings.value),
            )
        player.playbackParameters = playbackParameters
        player.setMediaSource(engine.createMediaSource(request.source, streamClient, request.offline), position)
        player.prepare()
        player.playWhenReady = playWhenReady
        _state.update { it.copy(positionMs = position, error = null, isBuffering = true) }
        startTicker()
    }

    private fun onTracks(described: List<TrackInfo>) {
        _state.update {
            it.copy(
                qualities = TrackOptions.videoQualities(described),
                videoHeight = TrackOptions.selectedVideoHeight(described) ?: it.videoHeight,
                audioOptions = TrackOptions.audioOptions(described),
                subtitleOptions = TrackOptions.subtitleOptions(described),
            )
        }
    }

    companion object {
        private const val TAG = "DarkFlixPlayer"
        private const val STREAM_READ_TIMEOUT_SECONDS = 30L
        private const val MAX_LOGGED_CAUSES = 4
        internal const val AUTO_START_TIMEOUT_MS = PlaybackController.AUTO_START_TIMEOUT_MS

        fun factory(
            context: Context,
            sessionKey: String,
            container: AppContainer,
            onEpisodeChanged: ((String, String?) -> Unit)? = null,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    PlayerViewModel(
                        engine = Media3PlayerEngine(
                            appContext = context.applicationContext,
                            downloadCache = (container as? AndroidAppContainer)?.downloadCache,
                        ),
                        sessionKey = sessionKey,
                        sessions = container.playbackSessions,
                        providerManager = container.providerManager,
                        library = container.library,
                        preferences = container.playerPreferences,
                        httpClient = container.httpClient,
                        applicationScope = container.applicationScope,
                        onEpisodeChanged = onEpisodeChanged,
                        sourceMemory = container.sourceMemory,
                        isOnline = container::isOnline,
                        isValidated = container::isNetworkValidated,
                        downloads = container.downloads,
                    )
                }
            }
    }
}
