package com.darkflix.tv.ui.player

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.ViewModel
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
import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.ContinuationResult
import com.darkflix.tv.playback.EpisodeContinuation
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.FallbackResult
import com.darkflix.tv.playback.Media3Tracks
import com.darkflix.tv.playback.PlaybackErrors
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.PlaybackRecovery
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.ProgressSavePolicy
import com.darkflix.tv.playback.SourceFallback
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.playback.TrackInfo
import com.darkflix.tv.playback.TrackKey
import com.darkflix.tv.playback.TrackKind
import com.darkflix.tv.playback.TrackOption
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
import com.darkflix.tv.playback.key
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderResult
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit

/** Error shown over the player, with the recovery actions that make sense. */
data class PlayerErrorUi(
    val message: String,
    /** Another source of [PlaybackRequest.alternatives] has not been tried yet. */
    val canTryNextSource: Boolean,
    /** A "Source suivante" resolution is running. */
    val busy: Boolean = false,
)

/** Everything the player screen renders. */
data class PlayerUiState(
    val request: PlaybackRequest?,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = true,
    val isEnded: Boolean = false,
    val positionMs: Long = 0L,
    /** 0 while unknown. */
    val durationMs: Long = 0L,
    val videoHeight: Int? = null,
    val qualities: List<Int> = emptyList(),
    /** Forced quality, or null for automatic. */
    val selectedQuality: Int? = null,
    val audioOptions: List<TrackOption> = emptyList(),
    val subtitleOptions: List<TrackOption> = emptyList(),
    val speed: Float = 1f,
    val isMuted: Boolean = false,
    val activeVideoEnhancement: VideoEnhancement = VideoEnhancement.OFF,
    val activeVideoPicture: VideoPictureMode = VideoPictureMode.OFF,
    val error: PlayerErrorUi? = null,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    /** An adjacent episode is being searched. */
    val episodeBusy: Boolean = false,
    /** Short message shown for a few seconds (episode not found, track unavailable...). */
    val notice: String? = null,
    /** Seconds before the next episode starts, while the autoplay countdown runs. */
    val countdownSeconds: Int? = null,
) {
    val isEmbed: Boolean get() = request?.source?.kind == StreamKind.WEB_EMBED
    val subtitlesOff: Boolean get() = subtitleOptions.none { it.selected }
}

/**
 * Owns the ExoPlayer of one playback session, outside composition.
 *
 * The screen calls [attach] when it appears and [detach] when it leaves: [detach] saves the position
 * (on the application scope, so the write survives the screen) and releases the player; [attach]
 * rebuilds it at the last known position. [onCleared] detaches too, so nothing leaks whether or not
 * the navigation scopes view models to its entries.
 *
 * Changing episode: when [onEpisodeChanged] is set, the host replaces the screen (and so creates a new
 * view model for the same [sessionKey], which starts from the session replaced here). This view model
 * then only saves the old episode, releases its player and retires: it never loads the new episode, so
 * it neither starts it twice nor writes its progress. Without [onEpisodeChanged] the new episode is
 * loaded in place.
 */
@OptIn(UnstableApi::class)
class PlayerViewModel internal constructor(
    private val engine: PlayerEngine,
    private val sessionKey: String,
    private val sessions: PlaybackSessionStore,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    private val preferences: PlayerPreferences,
    httpClient: OkHttpClient,
    private val applicationScope: CoroutineScope,
    private val onEpisodeChanged: ((String, String?) -> Unit)? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Learns which sources play and which do not start; it orders "Lecture auto" the next time. */
    private val sourceMemory: SourceMemory = SourceMemory.None,
    /** Without a network every source fails: nothing is then skipped or remembered against a source. */
    private val isOnline: () -> Boolean = { true },
    /** A failure is only remembered against a source on a network known to reach the Internet. */
    private val isValidated: () -> Boolean = isOnline,
) : ViewModel() {

    /**
     * Media requests share the app pool but not its 50 MB disk cache (video segments would evict
     * metadata), and have no call timeout: a progressive download legitimately lasts the whole film.
     */
    private val streamClient: OkHttpClient = httpClient.newBuilder()
        .cache(null)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val continuation = EpisodeContinuation(
        providerManager = providerManager,
        resumePositionMs = { media, season, episode ->
            library.progress(media.id, season.number, episode.number)?.resumePositionMs ?: 0L
        },
        rankForAuto = {
            SourceRanking.rank(it, preferences.settings.value.preferredAudioLanguage, sourceMemory::score, sourceMemory::height)
        },
    )
    private val savePolicy = ProgressSavePolicy()

    private val _state = MutableStateFlow(PlayerUiState(request = sessions.get(sessionKey)))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val _player = MutableStateFlow<ExoPlayer?>(null)

    /** The current ExoPlayer, for the PlayerView; null while detached or for web embeds. */
    val player: StateFlow<ExoPlayer?> = _player.asStateFlow()

    private var mediaSession: MediaSession? = null
    private var triedSources: Set<String> = emptySet()
    private var lastPositionMs: Long = _state.value.request?.startPositionMs ?: 0L
    private var lastDurationMs: Long = 0L
    private var attached = false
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

    /** The host took over the session for another episode: this instance must not play or save anything. */
    private var handedOver = false
    private var tickerJob: Job? = null
    private var countdownJob: Job? = null
    private var episodeJob: Job? = null
    private var noticeJob: Job? = null
    private var adjacencyJob: Job? = null
    private var startWatchdogJob: Job? = null

    /** Sources that have shown a picture, per episode: a reload of one of them is not a failed start. */
    private val startedSources = mutableSetOf<String>()

    /** Source the viewer asked to reload: it is theirs, nothing moves away from it by itself. */
    private var retriedSource: String? = null

    /** The move to another source in progress; only one runs at a time. */
    private var fallbackJob: Job? = null

    /** Recoveries in a row that did not hold, and the source they are about (see [PlaybackRecovery]). */
    private var recoveryAttempts = 0
    private var recoveringSource: String? = null

    /** The app is in the background: nothing may start playing. */
    private var stopped = false

    /** Time the current source has been playing, and whether that already counted as a success. */
    private var playedMs = 0L
    private var successRecorded = false

    /** The web embed whose stream is playing natively; kept so a native failure can fall back to the page. */
    private var capturedFrom: PlaybackRequest? = null

    /** Key of the embed whose native playback failed: it is shown as a page from then on. */
    private var captureDisabledKey: String? = null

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

    /** Whether the page of [source] may hand its stream over to the native player. */
    /**
     * Where a web page opened now must start: the saved progress on the first open (the state only gets it
     * once the player attaches), or where the previous source or the captured stream was.
     */
    fun embedStartPositionMs(): Long = lastPositionMs

    fun canCapture(source: com.darkflix.tv.provider.StreamSource): Boolean =
        source.kind == StreamKind.WEB_EMBED && source.key != captureDisabledKey

    /**
     * A web embed asked for an HLS manifest: play it in ExoPlayer instead of the page (no ads, remote
     * control, saved progress). The session keeps the embed, so leaving and coming back re-captures.
     */
    fun playCaptured(stream: CapturedStream) {
        val request = _state.value.request ?: return
        if (handedOver || !canCapture(request.source)) return
        if (!StreamMedia.isAllowedUrl(stream.url, StreamKind.HLS)) return
        capturedFrom = request
        val native = request.source.copy(
            kind = StreamKind.HLS,
            url = stream.url,
            headers = stream.headers,
            subtitles = request.source.subtitles + stream.subtitles,
            navigationAllowedHosts = emptySet(),
        )
        load(request.copy(source = native), lastPositionMs, resetTries = false)
    }

    // ------------------------------------------------------------ lifecycle

    /** Starts (or restarts after [detach]) playback of the session at the last known position. */
    fun attach() {
        if (attached || handedOver) return
        val request = _state.value.request ?: return
        attached = true
        load(request, lastPositionMs, resetTries = false)
    }

    /** Saves the position and releases the player. Safe to call several times. */
    fun detach() {
        if (!attached) return
        attached = false
        saveProgress(forced = true)
        stopPlayback()
    }

    private fun stopPlayback() {
        countdownJob?.cancel()
        tickerJob?.cancel()
        startWatchdogJob?.cancel()
        releasePlayer()
    }

    /** The host replaces this screen by one for the new episode: stop everything, silently. */
    private fun retire() {
        handedOver = true
        attached = false
        adjacencyJob?.cancel()
        stopPlayback()
        // The old screen stays on for the transition: show a spinner over black rather than a frozen player.
        _state.update { it.copy(isPlaying = false, isBuffering = false, episodeBusy = true) }
    }

    /** The app is back in front of the viewer. */
    fun onStart() {
        stopped = false
    }

    /** The app goes to the background: pause and save. */
    fun onStop() {
        stopped = true
        _player.value?.pause()
        saveProgress(forced = true)
    }

    override fun onCleared() {
        detach()
        super.onCleared()
    }

    // ------------------------------------------------------------ transport

    fun togglePlayPause() {
        val player = _player.value ?: return
        if (player.isPlaying) {
            player.pause()
        } else {
            if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
            player.play()
        }
    }

    fun toggleMute() {
        val muted = !_state.value.isMuted
        _player.value?.volume = if (muted) 0f else 1f
        _state.update { it.copy(isMuted = muted) }
    }

    /** Relative seek; never jumps to 0 when the duration is still unknown. */
    fun seekBy(deltaMs: Long) {
        val player = _player.value ?: return
        val target = PlaybackFormatting.seekTarget(player.currentPosition, deltaMs, player.duration)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    /**
     * D-pad seek: [direction] is the sign of the move, [repeatCount] the key-repeat count (a held key
     * goes further, see [seekTarget]) and [baseStepMs] the length of one step.
     */
    fun seekStep(direction: Int, repeatCount: Int, baseStepMs: Long = DEFAULT_SEEK_STEP_MS) {
        val player = _player.value ?: return
        val target = seekTarget(player.currentPosition, player.duration, direction, repeatCount, baseStepMs)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun seekTo(positionMs: Long) {
        val player = _player.value ?: return
        val target = PlaybackFormatting.seekTarget(0L, positionMs, player.duration)
        player.seekTo(target)
        _state.update { it.copy(positionMs = target) }
    }

    fun replay() {
        cancelCountdown()
        val player = _player.value ?: return
        _state.update { it.copy(isEnded = false) }
        player.seekTo(0L)
        player.play()
    }

    fun setSpeed(speed: Float) {
        _player.value?.playbackParameters = PlaybackParameters(speed)
        _state.update { it.copy(speed = speed) }
    }

    // ------------------------------------------------------------ errors and sources

    /** Reloads the same source at the last position reached before the error. */
    fun retry() {
        val request = _state.value.request ?: return
        retriedSource = startedKey(request)
        recoveryAttempts = 0
        if (handedOver || fallbackJob?.isActive == true) return
        if (request.source.unresolved == null) {
            load(request, lastPositionMs, resetTries = false)
        } else {
            reload(request, PlaybackRecovery.Step(delayMs = 0L, renewLink = true))
        }
    }

    /**
     * The server refused the stream being played: tries to carry on with the same source, behind the
     * buffering wheel, before anything is said to the viewer. False when there is nothing left to try.
     */
    private fun recover(request: PlaybackRequest, error: PlaybackException, httpStatus: Int?): Boolean {
        if (!attached || !PlaybackRecovery.handles(error.errorCode) || !isOnline()) return false
        val started = hasStarted(request)
        // Before its first picture, another source (or the page the stream came from) is the better answer.
        val hasOtherWay = pageOf(request) != null || SourceFallback.hasNext(request, triedSources + request.source.key)
        if (!started && hasOtherWay) return false
        val key = startedKey(request)
        if (recoveringSource != key) recoveryAttempts = 0
        recoveringSource = key
        val step = PlaybackRecovery.next(recoveryAttempts, httpStatus, started) ?: return false
        recoveryAttempts++
        Log.i(TAG, "Stream refused; recovery $recoveryAttempts in ${step.delayMs}ms, renewLink=${step.renewLink}")
        reload(request, step)
        return true
    }

    /** Loads the source of [request] again where it stopped, playing or paused as the viewer left it. */
    private fun reload(request: PlaybackRequest, step: PlaybackRecovery.Step) {
        _state.update { it.copy(error = null, isBuffering = true) }
        fallbackJob = viewModelScope.launch {
            delay(step.delayMs)
            val captured = pageOf(request)
            // A captured stream gets its new link from its page, which is captured again.
            val next = if (step.renewLink && captured != null) captured else request.copy(source = linkFor(request.source, step))
            if (handedOver) return@launch
            // A captured stream belongs to its page: the session keeps the page.
            if (step.renewLink || captured == null) capturedFrom = null
            if (capturedFrom == null) sessions.replace(sessionKey, next)
            // The stopped player still takes the viewer's seeks and pauses.
            val stoppedPlayer = _player.value
            val position = stoppedPlayer?.currentPosition?.takeIf { it > 0L } ?: lastPositionMs
            val play = stoppedPlayer?.playWhenReady ?: true
            // This job ends here: load() must not cancel it.
            fallbackJob = null
            // A quality the viewer imposed gives way when it is the one being refused: another often answers.
            load(next, position, resetTries = false, play = play, anyQuality = recoveryAttempts > 1)
        }
    }

    /** The web page the stream of [request] was captured from, if it was. */
    private fun pageOf(request: PlaybackRequest): PlaybackRequest? =
        capturedFrom?.takeIf { it.source.key == request.source.key && it.episode == request.episode }

    /** [source] with a new link when [step] asks for one and the provider has one, or as it is. */
    private suspend fun linkFor(source: StreamSource, step: PlaybackRecovery.Step): StreamSource {
        if (!step.renewLink) return source
        return (providerManager.renew(source) as? ProviderResult.Success)?.value ?: source
    }

    /** Resolves the next untried alternative and continues from the same position. */
    fun nextSource() = fallBack(keepPage = false)

    /**
     * [keepPage] looks for the next source without touching what is on screen, and leaves it there when
     * none can be prepared.
     */
    private fun fallBack(keepPage: Boolean, onFound: () -> Boolean = { true }) {
        val request = _state.value.request ?: return
        if (handedOver || fallbackJob?.isActive == true) return
        if (!keepPage) _state.update { it.copy(error = (it.error ?: PlayerErrorUi("", true)).copy(busy = true)) }
        fallbackJob = viewModelScope.launch {
            when (val result = SourceFallback.next(request, triedSources, providerManager::resolve)) {
                is FallbackResult.Found -> {
                    // The session now belongs to the next screen: never overwrite it.
                    if (handedOver) return@launch
                    if (!onFound()) return@launch
                    triedSources = result.tried
                    capturedFrom = null
                    val next = SourceFallback.switchTo(request, result.source, lastPositionMs)
                    sessions.replace(sessionKey, next)
                    // This job ends here: load() must not cancel it.
                    fallbackJob = null
                    load(next, lastPositionMs, resetTries = false)
                }
                is FallbackResult.Exhausted -> {
                    triedSources = result.tried
                    if (keepPage) {
                        showNotice(AppStrings.get(R.string.player_no_other_source))
                        return@launch
                    }
                    val message = AppStrings.get(R.string.player_no_other_source) +
                        (result.lastError?.let { " ($it)" } ?: "")
                    _state.update { it.copy(error = PlayerErrorUi(message, canTryNextSource = false)) }
                }
            }
        }
    }

    /** For web embeds: report that the embedded page failed (timeout, crash). */
    fun reportEmbedFailure(message: String) {
        val request = _state.value.request ?: return
        val online = isOnline()
        if (isValidated() && !hasStarted(request)) sourceMemory.recordFailure(request.source)
        val hasNext = SourceFallback.hasNext(request, triedSources + request.source.key)
        _state.update { it.copy(error = PlayerErrorUi(message, hasNext)) }
        // A dead embed is skipped on its own: the viewer should not have to press "Source suivante" ten times.
        if (hasNext && online) {
            showNotice(AppStrings.get(R.string.player_source_unavailable_next))
            nextSource()
        }
    }

    /**
     * "Lecture auto": the embedded page loaded but no video ever showed in it. Unlike [reportEmbedFailure]
     * this never replaces the page by an error: with nothing else to try, the page stays usable.
     */
    fun skipSilentEmbed(stillSilent: () -> Boolean = { true }) {
        val request = _state.value.request ?: return
        if (!request.auto || handedOver || _state.value.error != null || !isOnline()) return
        if (!SourceFallback.hasNext(request, triedSources + request.source.key)) return
        if (hasStarted(request) || retriedSource == startedKey(request)) return
        // The page may only be waiting for a click: it is dropped once there is something to replace it.
        fallBack(keepPage = true) {
            // Preparing the next source takes a moment: the viewer may have started this page meanwhile.
            stillSilent().also { silent ->
                if (silent) {
                    if (isValidated()) sourceMemory.recordFailure(request.source)
                    showNotice(AppStrings.get(R.string.player_source_wont_start))
                }
            }
        }
    }

    /** The embedded page played its video long enough to count as working. */
    fun recordEmbedSuccess() {
        val request = _state.value.request ?: return
        if (request.source.kind != StreamKind.WEB_EMBED) return
        startedSources += startedKey(request)
        sourceMemory.recordSuccess(request.source)
    }

    /**
     * Where the embedded page's own video is: kept like the native player's position, so the title resumes
     * there (in the page, in the captured stream or in the next source) and is saved every few seconds.
     */
    fun reportEmbedPosition(from: PlaybackRequest?, playback: EmbedPlayback) {
        val request = _state.value.request ?: return
        if (handedOver || request.source.kind != StreamKind.WEB_EMBED) return
        // The previous page can still report after a change of episode or source: not this request's.
        if (from == null || from.source.key != request.source.key || from.episode?.id != request.episode?.id) return
        if (!PlaybackFormatting.isKnownDuration(playback.durationMs)) return
        lastPositionMs = playback.positionMs.coerceAtLeast(0L)
        lastDurationMs = playback.durationMs
        if (savePolicy.shouldSaveOnTick(clock(), playback.isPlaying, lastPositionMs, lastDurationMs)) {
            saveProgress(forced = false)
        }
    }

    private fun startedKey(request: PlaybackRequest) = "${request.episode?.id}/${request.source.key}"

    private fun hasStarted(request: PlaybackRequest) = startedKey(request) in startedSources

    // ------------------------------------------------------------ tracks

    fun selectQuality(height: Int?) {
        val player = _player.value ?: return
        val params = if (height == null) {
            Media3Tracks.withAutoQuality(player.trackSelectionParameters)
        } else {
            Media3Tracks.withVideoHeight(player.trackSelectionParameters, player.currentTracks, height)
        }
        if (params == null) {
            showNotice(AppStrings.get(R.string.player_resolution_gone))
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
            showNotice(AppStrings.get(R.string.player_audio_gone))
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
            showNotice(AppStrings.get(R.string.player_subtitles_gone))
            return
        }
        player.trackSelectionParameters = params
        val language = _state.value.subtitleOptions.firstOrNull { it.key == key }?.language
        preferences.update { it.copy(subtitlesEnabled = true, preferredSubtitleLanguage = language ?: it.preferredSubtitleLanguage) }
    }

    // ------------------------------------------------------------ episodes

    fun changeEpisode(direction: EpisodeDirection) {
        if (handedOver || episodeJob?.isActive == true) return
        val current = _state.value.request ?: return
        cancelCountdown()
        episodeJob = viewModelScope.launch {
            _state.update { it.copy(episodeBusy = true) }
            val result = continuation.resolve(current, direction)
            _state.update { it.copy(episodeBusy = false) }
            when (result) {
                is ContinuationResult.Ready -> {
                    saveProgress(forced = true)
                    sessions.replace(sessionKey, result.request)
                    val handOver = onEpisodeChanged
                    if (handOver == null) {
                        load(result.request, result.request.startPositionMs, resetTries = true)
                    } else {
                        // The session is replaced first so the new view model reads the new episode.
                        retire()
                        handOver(result.request.season?.id ?: "", result.request.episode?.id)
                    }
                }
                ContinuationResult.NoEpisode -> showNotice(
                    if (direction == EpisodeDirection.NEXT) AppStrings.get(R.string.player_no_next_episode) else AppStrings.get(R.string.player_no_previous_episode),
                )
                is ContinuationResult.Unavailable -> showNotice(result.message)
            }
        }
    }

    fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _state.update { it.copy(countdownSeconds = null) }
    }

    // ------------------------------------------------------------ loading

    private fun load(
        request: PlaybackRequest,
        startPositionMs: Long,
        resetTries: Boolean,
        play: Boolean = true,
        anyQuality: Boolean = false,
    ) {
        if (handedOver) return
        if (resetTries) triedSources = emptySet()
        savePolicy.reset()
        cancelCountdown()
        lastPositionMs = startPositionMs.coerceAtLeast(0L)
        lastDurationMs = 0L
        fallbackJob?.cancel()
        playedMs = 0L
        successRecorded = false
        startWatchdogJob?.cancel()
        _state.update {
            it.copy(
                request = request,
                isPlaying = false,
                isBuffering = true,
                isEnded = false,
                positionMs = lastPositionMs,
                durationMs = 0L,
                videoHeight = null,
                qualities = emptyList(),
                selectedQuality = preferences.settings.value.maxVideoHeight.takeUnless { anyQuality },
                audioOptions = emptyList(),
                subtitleOptions = emptyList(),
                activeVideoEnhancement = VideoEnhancement.OFF,
                activeVideoPicture = VideoPictureMode.OFF,
                error = null,
            )
        }
        enhancementGate?.set(false)
        pictureGate?.set(false)
        enhancementFormat = null
        enhancementSuspended = false
        enhancementPerformanceMonitor.reset()
        refreshAdjacency(request)
        if (!attached) return

        if (request.source.kind == StreamKind.WEB_EMBED) {
            releasePlayer()
            markEmbedViewed(request)
            return
        }
        if (!StreamMedia.isAllowedUrl(request.source.url, request.source.kind)) {
            releasePlayer()
            showError(AppStrings.get(R.string.player_stream_refused))
            return
        }
        enhancementFormat = null
        enhancementSuspended = false
        enhancementPerformanceMonitor.reset()
        enhancementGate?.set(false)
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
        player.playbackParameters = PlaybackParameters(_state.value.speed)
        player.setMediaSource(engine.createMediaSource(request.source, streamClient), lastPositionMs)
        player.prepare()
        // A source found while the app is in the background waits for the viewer.
        player.playWhenReady = play && !stopped
        startTicker()
        startWatchdog(request)
    }

    /**
     * "Lecture auto" only: a source that shows no picture within [AUTO_START_TIMEOUT_MS] (its playlist answers
     * but its segments never come) is remembered as failed and the next one is tried. A captured embed is
     * left to the fallback to its page, and a source the viewer picked is never skipped behind their back.
     */
    private fun startWatchdog(request: PlaybackRequest) {
        if (!request.auto || capturedFrom != null) return
        if (hasStarted(request) || retriedSource == startedKey(request)) return
        startWatchdogJob = viewModelScope.launch {
            // Time only counts while the player is meant to play: a pause (or the app in the background,
            // which pauses) is not a source that does not start.
            var waitedMs = 0L
            while (waitedMs < AUTO_START_TIMEOUT_MS) {
                delay(TICK_MS)
                if (hasStarted(request)) return@launch
                waitedMs = if (_player.value?.playWhenReady == true) waitedMs + TICK_MS else 0L
            }
            val state = _state.value
            if (handedOver || state.error != null || !isOnline()) return@launch
            if (state.request?.source?.key != request.source.key) return@launch
            if (!SourceFallback.hasNext(request, triedSources + request.source.key)) return@launch
            if (isValidated()) sourceMemory.recordFailure(request.source)
            showNotice(AppStrings.get(R.string.player_source_wont_start))
            // Given up: it must neither start late over the next one nor raise errors of its own.
            tickerJob?.cancel()
            releasePlayer()
            nextSource()
        }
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

    private fun releasePlayer() {
        tickerJob?.cancel()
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

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                val player = _player.value ?: break
                val position = player.currentPosition.coerceAtLeast(0L)
                val duration = player.duration
                val healthy = _state.value.error == null && player.playbackState != Player.STATE_IDLE
                if (healthy && player.isPlaying) {
                    playedMs += TICK_MS
                    if (playedMs >= PlaybackRecovery.RECOVERED_AFTER_MS) recoveryAttempts = 0
                    if (!successRecorded && playedMs >= SUCCESS_AFTER_MS) {
                        successRecorded = true
                        _state.value.request?.source?.let { source ->
                            sourceMemory.recordSuccess(source)
                            // The best picture on offer, not the one playing: an adaptive stream may still be
                            // on its first, lower variant, or held down by the viewer's quality cap.
                            val best = Media3Tracks.bestVideoHeight(player.currentTracks).takeIf { it > 0 }
                                ?: player.videoFormat?.let { SourceRanking.pictureHeight(it.width, it.height) }
                            best?.let { sourceMemory.recordHeight(source, it) }
                        }
                    }
                }
                if (healthy) {
                    lastPositionMs = position
                    if (PlaybackFormatting.isKnownDuration(duration)) lastDurationMs = duration
                    _state.update { it.copy(positionMs = position, durationMs = duration.coerceAtLeast(0L)) }
                    if (savePolicy.shouldSaveOnTick(clock(), player.isPlaying, position, duration)) {
                        saveProgress(forced = false)
                    }
                }
                delay(TICK_MS)
            }
        }
    }

    private fun playerListenerFor(owner: ExoPlayer) = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            if (_player.value !== owner) return
            _state.update {
                it.copy(
                    // A refused stream stops the player while the same source is being loaded again.
                    isBuffering = playbackState == Player.STATE_BUFFERING ||
                        (playbackState == Player.STATE_IDLE && fallbackJob?.isActive == true),
                    isEnded = playbackState == Player.STATE_ENDED,
                    durationMs = owner.duration.coerceAtLeast(0L),
                )
            }
            // Ready means the stream answered, even if the viewer paused before its first picture.
            if (playbackState == Player.STATE_READY) _state.value.request?.let { startedSources += startedKey(it) }
            if (playbackState == Player.STATE_ENDED) onEnded(owner)
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (_player.value !== owner) return
            if (isPlaying) _state.value.request?.let { startedSources += startedKey(it) }
            _state.update { it.copy(isPlaying = isPlaying) }
            // A user pause: the player is ready but no longer wants to play.
            if (!isPlaying && owner.playbackState == Player.STATE_READY && !owner.playWhenReady) {
                lastPositionMs = owner.currentPosition.coerceAtLeast(0L)
                saveProgress(forced = true)
            }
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
            if (position > 0L) lastPositionMs = position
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
                showNotice(AppStrings.get(R.string.player_effect_unavailable_resume))
                restartNativePlayer(withEnhancement = false)
                return
            }
            // This source is already being replaced: its late errors change nothing.
            if (fallbackJob?.isActive == true) return
            saveProgress(forced = true)
            val current = _state.value.request
            val embed = current?.let(::pageOf)
            if (current != null && recover(current, error, refusal?.responseCode)) return
            if (embed != null) {
                // The captured stream did not play (expired token, refused headers): show the page instead.
                capturedFrom = null
                captureDisabledKey = embed.source.key
                showNotice(AppStrings.get(R.string.player_native_failed))
                load(embed, lastPositionMs, resetTries = false)
                return
            }
            showError(PlaybackErrors.messageFor(error.errorCode))
            // A source that failed before its first picture is remembered; one that played for a while and
            // then dropped is not a dead source.
            val online = isOnline()
            val started = current != null && hasStarted(current)
            if (isValidated() && !started && current != null) sourceMemory.recordFailure(current.source)
            val autoSkip = current != null && current.auto && !started && retriedSource != startedKey(current)
            if (online && (PlaybackErrors.shouldAutoTryNext(error.errorCode) || autoSkip)) {
                val canTryNext = current != null &&
                    SourceFallback.hasNext(current, triedSources + current.source.key)
                if (canTryNext) nextSource()
            }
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
            showNotice(AppStrings.get(R.string.player_enhancement_paused))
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
            showNotice(AppStrings.get(R.string.player_effect_unavailable))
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
        player.setMediaSource(engine.createMediaSource(request.source, streamClient), position)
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

    private fun onEnded(player: ExoPlayer) {
        val duration = player.duration
        if (PlaybackFormatting.isKnownDuration(duration)) {
            lastPositionMs = duration
            lastDurationMs = duration
        }
        saveProgress(forced = true)
        if (preferences.settings.value.autoplayNextEpisode && _state.value.hasNext) startCountdown()
    }

    private fun startCountdown() {
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            for (seconds in AUTOPLAY_COUNTDOWN_SECONDS downTo 1) {
                _state.update { it.copy(countdownSeconds = seconds) }
                delay(1_000)
            }
            _state.update { it.copy(countdownSeconds = null) }
            countdownJob = null
            changeEpisode(EpisodeDirection.NEXT)
        }
    }

    private fun refreshAdjacency(request: PlaybackRequest) {
        adjacencyJob?.cancel()
        if (request.episode == null) {
            _state.update { it.copy(hasPrevious = false, hasNext = false) }
            return
        }
        adjacencyJob = viewModelScope.launch {
            val previous = continuation.adjacentEpisode(request, EpisodeDirection.PREVIOUS) != null
            val next = continuation.adjacentEpisode(request, EpisodeDirection.NEXT) != null
            _state.update { it.copy(hasPrevious = previous, hasNext = next) }
        }
    }

    private fun showError(message: String) {
        val request = _state.value.request
        val canTryNext = request != null && SourceFallback.hasNext(request, triedSources + request.source.key)
        _state.update { it.copy(error = PlayerErrorUi(message, canTryNext), isBuffering = false) }
    }

    private fun showNotice(message: String) {
        noticeJob?.cancel()
        _state.update { it.copy(notice = message) }
        noticeJob = viewModelScope.launch {
            delay(NOTICE_MS)
            _state.update { it.copy(notice = null) }
        }
    }

    // ------------------------------------------------------------ progress

    /**
     * Writes the last known position. Runs on the application scope so the write completes even when
     * the screen (and this view model) goes away right after.
     */
    private fun saveProgress(forced: Boolean) {
        if (handedOver) return
        val request = _state.value.request ?: return
        // A web page's position is only known once its video reported one (see [reportEmbedPosition]):
        // until then the duration is unknown and nothing is saved.
        val position = lastPositionMs
        val duration = lastDurationMs
        if (forced && !savePolicy.shouldSaveForced(position, duration)) return
        if (!ProgressSavePolicy.isSaveable(position, duration)) return
        savePolicy.markSaved(clock(), position)
        applicationScope.launch {
            try {
                library.saveProgress(request.media, request.season, request.episode, position, duration)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Progress not saved: ${error::class.java.simpleName}")
            }
        }
    }

    /** Records that the title was opened: its position is saved only once the page's video reports one. */
    private fun markEmbedViewed(request: PlaybackRequest) {
        applicationScope.launch {
            try {
                library.markViewed(request.media)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w(TAG, "Viewed marker not saved: ${error::class.java.simpleName}")
            }
        }
    }

    companion object {
        private const val TAG = "DarkFlixPlayer"
        private const val TICK_MS = 500L
        private const val NOTICE_MS = 4_000L
        private const val STREAM_READ_TIMEOUT_SECONDS = 30L

        /** "Lecture auto" gives a source this long to show a picture before moving on. */
        internal const val AUTO_START_TIMEOUT_MS = 15_000L

        /** Playing this long counts as "this source works". */
        private const val SUCCESS_AFTER_MS = 10_000L
        private const val MAX_LOGGED_CAUSES = 4
        const val AUTOPLAY_COUNTDOWN_SECONDS = 10

        fun factory(
            context: Context,
            sessionKey: String,
            container: AppContainer,
            onEpisodeChanged: ((String, String?) -> Unit)? = null,
        ): ViewModelProvider.Factory =
            viewModelFactory {
                initializer {
                    PlayerViewModel(
                        engine = Media3PlayerEngine(context.applicationContext),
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
                    )
                }
            }
    }
}
