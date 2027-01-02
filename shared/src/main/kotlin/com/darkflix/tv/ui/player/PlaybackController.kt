package com.darkflix.tv.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.AppLog
import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.Texts
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.playback.CapturedStream
import com.darkflix.tv.playback.ContinuationResult
import com.darkflix.tv.playback.EmbedPlayback
import com.darkflix.tv.playback.EpisodeContinuation
import com.darkflix.tv.playback.EpisodeDirection
import com.darkflix.tv.playback.FallbackResult
import com.darkflix.tv.playback.PanelGroup
import com.darkflix.tv.playback.PanelModel
import com.darkflix.tv.playback.PickPreference
import com.darkflix.tv.playback.PlaybackErrors
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.PlaybackRecovery
import com.darkflix.tv.playback.PlaybackRequest
import com.darkflix.tv.playback.PlaybackSessionStore
import com.darkflix.tv.playback.PlayerPreferences
import com.darkflix.tv.playback.ProgressSavePolicy
import com.darkflix.tv.playback.ResumeCheck
import com.darkflix.tv.playback.ResumeVerdict
import com.darkflix.tv.playback.SourceFallback
import com.darkflix.tv.playback.SourceMemory
import com.darkflix.tv.playback.SourcePick
import com.darkflix.tv.playback.SourceRanking
import com.darkflix.tv.playback.StreamMedia
import com.darkflix.tv.playback.TrackOption
import com.darkflix.tv.playback.VideoEnhancement
import com.darkflix.tv.playback.VideoPictureMode
import com.darkflix.tv.playback.key
import com.darkflix.tv.playback.sameAs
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Error shown over the player, with the recovery actions that make sense. */
data class PlayerErrorUi(
    val message: String,
    /** Another source of [PlaybackRequest.alternatives] has not been tried yet. */
    val canTryNextSource: Boolean,
    /** A "Source suivante" resolution is running. */
    val busy: Boolean = false,
    /** The video ended and was too short to be the title: going back is offered rather than another try. */
    val tooShort: Boolean = false,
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
    /** Key of the source the viewer chose, while its link is being prepared. */
    val switchingSource: String? = null,
    /** Every provider and its players, for the in-player panel. */
    val sourceGroups: List<PanelGroup> = emptyList(),
    /** [PlaybackController.loadSources] is still waiting for a provider. */
    val searchingSources: Boolean = false,
    /** The source the viewer left, to go back to. */
    val previousSource: StreamSource? = null,
) {
    val isEmbed: Boolean get() = request?.source?.kind == StreamKind.WEB_EMBED
    val subtitlesOff: Boolean get() = subtitleOptions.none { it.selected }
}

/**
 * The rules of one playback session, the same on every platform: what to resume, when to move to another
 * source, how to carry on after a refusal, the next episode and the saved progress. A platform subclass
 * owns the native video player: it implements the `native` members and reports what its player does
 * through [onNativeState], [onNativePlayingChanged] and [onNativeFailure].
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
abstract class PlaybackController(
    private val sessionKey: String,
    private val sessions: PlaybackSessionStore,
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    protected val preferences: PlayerPreferences,
    private val applicationScope: CoroutineScope,
    private val onEpisodeChanged: ((String, String?) -> Unit)?,
    private val clock: () -> Long,
    /** Learns which sources play and which do not start; it orders "Lecture auto" the next time. */
    private val sourceMemory: SourceMemory,
    /** Without a network every source fails: nothing is then skipped or remembered against a source. */
    private val isOnline: () -> Boolean,
    /** A failure is only remembered against a source on a network known to reach the Internet. */
    private val isValidated: () -> Boolean,
    /** Offline downloads table: "previous/next" on an offline session stays inside the downloaded episodes. */
    private val downloads: DownloadRepository = DownloadRepository.unavailable(),
) : ViewModel() {

    private val continuation = EpisodeContinuation(
        providerManager = providerManager,
        resumePositionMs = { media, season, episode ->
            library.progress(media.id, season.number, episode.number)?.resumePositionMs ?: 0L
        },
        rankForAuto = {
            SourceRanking.rank(it, preferences.settings.value.preferredAudioLanguage, sourceMemory::score, sourceMemory::height)
        },
        supports = { supportsSource(it) },
    )
    private val savePolicy = ProgressSavePolicy()

    protected val _state = MutableStateFlow(PlayerUiState(request = sessions.get(sessionKey)))
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var triedSources: Set<String> = emptySet()
    protected var lastPositionMs: Long = _state.value.request?.startPositionMs ?: 0L
    private var lastDurationMs: Long = 0L
    protected var attached = false
        private set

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

    /** The viewer's own choice of another source, being prepared while the current one keeps playing. */
    private var switchJob: Job? = null

    /** Recoveries in a row that did not hold, and the source they are about (see [PlaybackRecovery]). */
    private var recoveryAttempts = 0
    private var recoveringSource: String? = null

    /** The app is in the background: nothing may start playing. */
    private var stopped = false

    /** The player's own pick gave way to the viewer's choice: it is owed if that choice cannot be played. */
    private var fallbackOwed = false

    /** Time the current source has been playing, and whether that already counted as a success. */
    private var playedMs = 0L
    private var successRecorded = false

    /** The web embed whose stream is playing natively; kept so a native failure can fall back to the page. */
    private var capturedFrom: PlaybackRequest? = null

    /** Key of the embed whose native playback failed: it is shown as a page from then on. */
    private var captureDisabledKey: String? = null

    // Everything below is about one episode: [forgetEpisode] drops it.

    private var episodeId: String? = _state.value.request?.episode?.id

    /** What [loadSources] found, by key; the other sources the panel lists are those of the session. */
    private val foundSources = mutableMapOf<String, StreamSource>()
    private var searchedProviders: Set<String> = emptySet()
    private var pendingProviders: Set<String> = emptySet()
    private var failedProviders: Set<String> = emptySet()
    private var sourcesJob: Job? = null

    /** Every provider answered: there is no need to search again. */
    private var sourcesComplete = false

    /** Sources the player tried by itself, per provider. */
    private val automaticTries = mutableMapOf<String, Int>()

    /** Last duration known for this episode, whichever source gave it. */
    private var knownDurationMs = 0L

    /** Set on a change of source, until the new video says how long it is. */
    private var resumeCheck: Resume? = null

    /** Where the previous source was left, when the current video was too short to carry on from there. */
    private var leftPositionMs: Long? = null

    /**
     * Set while the video on screen is not taken for the title, being too short to hold the place reached:
     * nothing it shows is saved, so that a placeholder never overwrites that place.
     */
    private var doubted: Resume? = null

    private class Resume(
        val oldDurationMs: Long,
        val positionMs: Long,
        val left: StreamSource?,
        /** The episode's or film's runtime, 0 when unknown. */
        val runtimeMs: Long,
    ) {
        /**
         * Too short to be the title: a placeholder or an extract. With a runtime, a video half as long is
         * plausible, and so is one half as long as the video left, the runtime being sometimes an average;
         * a video left that was only a clip says nothing. Without a runtime, only the video left and the
         * place reached tell.
         */
        fun isFarShorter(durationMs: Long) =
            if (runtimeMs > 0L) {
                durationMs < runtimeMs / 2 &&
                    (oldDurationMs < EmbedPlayback.MIN_CONTENT_MS || durationMs < oldDurationMs / 2)
            } else {
                durationMs < maxOf(oldDurationMs, positionMs) / 2
            }
    }

    // ------------------------------------------------------------ the native player

    /** Null when there is no native player: detached, or a web page is showing. */
    protected abstract val nativePositionMs: Long?

    /** Null without a player; zero or less while the duration is unknown. */
    protected abstract val nativeDurationMs: Long?

    /** Whether pictures are moving right now; null without a player. */
    protected abstract val nativePlaying: Boolean?

    /** Whether the player is meant to play, even if it is still loading; null without a player. */
    protected abstract val nativePlayWhenReady: Boolean?
    protected abstract val nativeEnded: Boolean

    /** The player stopped, typically after an error: its position is not to be trusted. */
    protected abstract val nativeIdle: Boolean

    protected abstract fun playNative()
    protected abstract fun pauseNative()
    protected abstract fun seekNative(positionMs: Long)
    protected abstract fun setNativeMuted(muted: Boolean)
    protected abstract fun setNativeSpeed(speed: Float)

    /** Creates the player if needed and loads [source] at [positionMs]. [anyQuality] drops a forced quality. */
    protected abstract fun startNative(source: StreamSource, positionMs: Long, playNow: Boolean, anyQuality: Boolean)
    protected abstract fun releaseNative()

    /** Something else is about to be loaded, natively or not. */
    protected open fun onLoadStarting() = Unit

    /** Height of the best picture the playing stream offers, when known. */
    protected open fun nativeBestHeight(): Int? = null

    // ------------------------------------------------------------ what the native player reports

    protected fun onNativeState(buffering: Boolean, idle: Boolean, ended: Boolean, ready: Boolean, durationMs: Long) {
        _state.update {
            it.copy(
                // A refused stream stops the player while the same source is being loaded again.
                isBuffering = buffering || (idle && fallbackJob?.isActive == true),
                isEnded = ended,
                durationMs = durationMs.coerceAtLeast(0L),
            )
        }
        // Ready means the stream answered, even if the viewer paused before its first picture.
        if (ready) _state.value.request?.let { startedSources += startedKey(it) }
        // Started past the end of a shorter video, a player is over at once: nothing was watched.
        if (checkResume(durationMs)) {
            _state.update { it.copy(isEnded = false) }
            return
        }
        if (ended) onEnded()
    }

    /** [pausedByViewer]: the player is ready but no longer wants to play. */
    protected fun onNativePlayingChanged(isPlaying: Boolean, pausedByViewer: Boolean) {
        if (isPlaying) _state.value.request?.let { startedSources += startedKey(it) }
        _state.update { it.copy(isPlaying = isPlaying) }
        if (pausedByViewer) {
            lastPositionMs = (nativePositionMs ?: lastPositionMs).coerceAtLeast(0L)
            saveProgress(forced = true)
        }
    }

    /** Keeps the position reached before an error, for whatever loads next. */
    protected fun rememberPosition(positionMs: Long) {
        if (positionMs > 0L) lastPositionMs = positionMs
    }

    /**
     * The native player gave up. [errorCode] is one of Media3's codes (see [PlaybackErrors]); [httpStatus]
     * is the server's answer when it refused.
     */
    protected fun onNativeFailure(errorCode: Int, httpStatus: Int?) {
        // This source is already being replaced: its late errors change nothing.
        if (fallbackJob?.isActive == true) return
        saveProgress(forced = true)
        val current = _state.value.request
        val embed = current?.let(::pageOf)
        if (current != null && recover(current, errorCode, httpStatus)) return
        if (embed != null) {
            // The captured stream did not play (expired token, refused headers): show the page instead.
            capturedFrom = null
            captureDisabledKey = embed.source.key
            showNotice(AppStrings.get(Texts.player_native_failed))
            load(embed, lastPositionMs, resetTries = false)
            return
        }
        showError(PlaybackErrors.messageFor(errorCode))
        // A source that failed before its first picture is remembered; one that played for a while and
        // then dropped is not a dead source.
        val online = isOnline()
        val started = current != null && hasStarted(current)
        if (isValidated() && !started && current != null) recordFailure(current.source)
        val autoSkip = current != null && current.auto && !started && retriedSource != startedKey(current)
        if (online && (PlaybackErrors.shouldAutoTryNext(errorCode) || autoSkip)) {
            if (current != null && hasAutomaticNext(current)) fallBack(automatic = true)
        }
    }

    // ------------------------------------------------------------ lifecycle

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

    /** Starts (or restarts after [detach]) playback of the session at the last known position. */
    fun attach() {
        if (attached || handedOver) return
        val request = _state.value.request ?: return
        attached = true
        sessions.hold(sessionKey)
        load(request, lastPositionMs, resetTries = false)
    }

    /** Saves the position and releases the player. Safe to call several times. */
    fun detach() {
        if (!attached) return
        attached = false
        saveProgress(forced = true)
        stopPlayback()
        sessions.release(sessionKey)
    }

    private fun stopPlayback() {
        countdownJob?.cancel()
        tickerJob?.cancel()
        startWatchdogJob?.cancel()
        cancelPendingSwitch()
        releasePlayer()
    }

    /** The host replaces this screen by one for the new episode: stop everything, silently. */
    private fun retire() {
        handedOver = true
        attached = false
        adjacencyJob?.cancel()
        sourcesJob?.cancel()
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
        pauseNative()
        saveProgress(forced = true)
    }

    override fun onCleared() {
        detach()
        super.onCleared()
    }

    // ------------------------------------------------------------ transport

    /** A video too short is over, behind what says so: only the actions offered there start anything. */
    private val endedTooShort: Boolean get() = _state.value.error?.tooShort == true

    fun togglePlayPause() {
        val playing = nativePlaying ?: return
        if (endedTooShort) return
        if (playing) {
            pauseNative()
        } else {
            if (nativeEnded) seekNative(0L)
            playNative()
        }
    }

    fun toggleMute() {
        val muted = !_state.value.isMuted
        setNativeMuted(muted)
        _state.update { it.copy(isMuted = muted) }
    }

    /** Relative seek; never jumps to 0 when the duration is still unknown. */
    fun seekBy(deltaMs: Long) {
        val position = nativePositionMs ?: return
        viewerSeek(PlaybackFormatting.seekTarget(position, deltaMs, nativeDurationMs ?: 0L))
    }

    fun seekTo(positionMs: Long) {
        val duration = nativeDurationMs ?: return
        viewerSeek(PlaybackFormatting.seekTarget(0L, positionMs, duration))
    }

    /** The viewer moved in the video: a shorter one is thereby accepted. */
    protected fun viewerSeek(targetMs: Long) {
        if (endedTooShort) return
        nativeDurationMs?.let(::accept)
        jumpTo(targetMs)
    }

    /**
     * The video on screen is the title after all. One far too short to be takes minutes of play: what the
     * lengths were compared with may itself have been wrong.
     */
    private fun accept(durationMs: Long) {
        val doubt = doubted ?: return
        if (!PlaybackFormatting.isKnownDuration(durationMs)) return
        if (doubt.isFarShorter(durationMs) && playedMs < FAR_SHORTER_ACCEPTED_AFTER_MS) return
        doubted = null
        knownDurationMs = durationMs
    }

    /** Moves the native player and shows the new position without waiting for the next tick. */
    protected fun jumpTo(targetMs: Long) {
        seekNative(targetMs)
        _state.update { it.copy(positionMs = targetMs) }
    }

    fun replay() {
        cancelCountdown()
        if (nativePlaying == null) return
        _state.update { it.copy(isEnded = false) }
        seekNative(0L)
        playNative()
    }

    fun setSpeed(speed: Float) {
        setNativeSpeed(speed)
        _state.update { it.copy(speed = speed) }
    }

    // ------------------------------------------------------------ errors and sources

    /** Reloads the same source at the last position reached before the error. */
    fun retry() {
        stayOnSource()
        val request = _state.value.request ?: return
        retriedSource = startedKey(request)
        recoveryAttempts = 0
        if (handedOver || fallbackJob?.isActive == true) return
        if (endedTooShort) {
            // It is over where it stands: another try plays it from its start.
            releasePlayer()
            lastPositionMs = 0L
        }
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
    private fun recover(request: PlaybackRequest, errorCode: Int, httpStatus: Int?): Boolean {
        if (!attached || !PlaybackRecovery.handles(errorCode) || !isOnline()) return false
        val started = hasStarted(request)
        // Before its first picture, another source (or the page the stream came from) is the better answer.
        val hasOtherWay = pageOf(request) != null || hasAutomaticNext(request)
        if (!started && hasOtherWay) return false
        val key = startedKey(request)
        if (recoveringSource != key) recoveryAttempts = 0
        recoveringSource = key
        val step = PlaybackRecovery.next(recoveryAttempts, httpStatus, started) ?: return false
        recoveryAttempts++
        AppLog.info(TAG, "Stream refused; recovery $recoveryAttempts in ${step.delayMs}ms, renewLink=${step.renewLink}")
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
            // The search may have added sources while this waited.
            val reloaded = next.copy(alternatives = _state.value.request?.alternatives ?: next.alternatives)
            if (capturedFrom == null) sessions.replace(sessionKey, reloaded)
            // The stopped player still takes the viewer's seeks and pauses.
            val position = nativePositionMs?.takeIf { it > 0L } ?: lastPositionMs
            val play = nativePlayWhenReady ?: true
            // This job ends here: load() must not cancel it.
            fallbackJob = null
            // A quality the viewer imposed gives way when it is the one being refused: another often answers.
            load(reloaded, position, resetTries = false, play = play, anyQuality = recoveryAttempts > 1)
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

    /**
     * "Source suivante": resolves the next untried alternative and continues from the same position. The
     * viewer asked, so it may come from another provider.
     */
    fun nextSource() {
        cancelPendingSwitch()
        fallBack(automatic = false)
    }

    /** Whether this device can play [source]; the others are listed but never picked. */
    open fun supportsSource(source: StreamSource): Boolean = true

    /**
     * The viewer picked [source] in the player: it takes over where the video is, and the one left stays in
     * the list. When it cannot be prepared, what is playing goes on.
     */
    fun switchSource(source: StreamSource) = switchSource(source, positionMs = null)

    /**
     * Drops the choice still being prepared, if any: the viewer has since asked for something else, or for
     * what is already playing.
     */
    fun cancelPendingSwitch() {
        switchJob?.cancel()
        switchJob = null
        _state.update { it.copy(switchingSource = null) }
    }

    /** The viewer stays with what is playing: whatever was being looked for to replace it is dropped. */
    fun stayOnSource() {
        if (handedOver) return
        cancelEpisodeSearch()
        cancelPendingSwitch()
    }

    /** The viewer's latest request wins: an adjacent episode still being searched is no longer wanted. */
    private fun cancelEpisodeSearch() {
        episodeJob?.cancel()
        episodeJob = null
        _state.update { it.copy(episodeBusy = false) }
    }

    /** Back to the source the viewer left, at the same place. */
    fun switchBack() {
        val previous = _state.value.previousSource ?: return
        switchSource(previous, leftPositionMs)
    }

    private fun switchSource(source: StreamSource, positionMs: Long?) {
        val request = _state.value.request ?: return
        if (handedOver) return
        if (source.sameAs(request.source)) {
            stayOnSource()
            return
        }
        cancelEpisodeSearch()
        // Pressed again while its link is being prepared: it is on its way.
        if (source.key == _state.value.switchingSource) return
        // Whatever was being prepared is no longer what the viewer wants, even if this one cannot play.
        cancelPendingSwitch()
        if (!supportsSource(source)) {
            showNotice(AppStrings.get(Texts.source_unsupported_here))
            return
        }
        _state.update { it.copy(switchingSource = source.key) }
        switchJob = viewModelScope.launch {
            // A source played before holds a link that may have expired: it is asked for again.
            val result = providerManager.resolve(source.unresolved ?: source)
            _state.update { it.copy(switchingSource = null) }
            if (handedOver || _state.value.request?.episode?.id != request.episode?.id) return@launch
            if (result !is ProviderResult.Success) {
                showNotice((result as? ProviderResult.Failure)?.error?.message ?: AppStrings.get(Texts.sources_none_prepared))
                payOwedFallback()
                return@launch
            }
            takeOver(result.value, positionMs)
        }
    }

    /**
     * "Automatique" for one provider: its best player takes over, or the next ones when it cannot be
     * prepared, [MAX_PROVIDER_TRIES] at most. When none can, what is playing goes on.
     */
    fun switchProviderAuto(providerId: String) {
        val request = _state.value.request ?: return
        if (handedOver) return
        cancelEpisodeSearch()
        val candidates = SourcePick.order(
            listedSources(request).filter { it.providerId == providerId },
            pickPreference(), sourceMemory::score, sourceMemory::height,
        )
        val none = AppStrings.get(Texts.player_provider_none, providerName(providerId))
        val first = candidates.firstOrNull()?.key
        if (first != null && first == _state.value.switchingSource) return
        cancelPendingSwitch()
        if (candidates.isEmpty()) {
            showNotice(none)
            return
        }
        switchJob = viewModelScope.launch {
            var failures = 0
            for (candidate in candidates) {
                if (failures >= MAX_PROVIDER_TRIES) break
                val current = _state.value.request ?: return@launch
                if (candidate.sameAs(current.source)) {
                    // Already playing: it is the pick, unless it just failed.
                    if (_state.value.error != null) continue
                    break
                }
                _state.update { it.copy(switchingSource = candidate.key) }
                val result = providerManager.resolve(candidate)
                if (handedOver || _state.value.request?.episode?.id != request.episode?.id) return@launch
                if (result is ProviderResult.Success) {
                    _state.update { it.copy(switchingSource = null) }
                    takeOver(result.value, positionMs = null)
                    return@launch
                }
                if (!isOnline()) {
                    _state.update { it.copy(switchingSource = null) }
                    showNotice(AppStrings.get(Texts.no_internet))
                    return@launch
                }
                if (isValidated()) recordFailure(candidate)
                triedSources = triedSources + candidate.key
                failures++
            }
            _state.update { it.copy(switchingSource = null) }
            if (failures > 0) {
                showNotice(none)
                payOwedFallback()
            }
        }
    }

    /** The viewer's choice, resolved, replaces what is on screen: at [positionMs], or where the video is. */
    private fun takeOver(source: StreamSource, positionMs: Long?) {
        val current = _state.value.request ?: return
        val failed = _state.value.error != null
        // Where the video is now, not when the source was clicked: it kept playing meanwhile.
        if (!nativeIdle) rememberPosition(nativePositionMs ?: 0L)
        saveProgress(forced = true)
        val play = nativePlayWhenReady ?: true
        val leaving = pageOf(current) ?: current
        val position = positionMs ?: doubted?.positionMs ?: lastPositionMs
        // The viewer's choice is never skipped behind their back.
        val next = SourceFallback.switchTo(leaving, source, position).copy(auto = false)
        // A source that failed is not somewhere to go back to, when there is an earlier one.
        _state.update { it.copy(previousSource = it.previousSource.takeIf { failed } ?: leaving.source) }
        leftPositionMs = null
        capturedFrom = null
        triedSources = triedSources - source.key
        if (failed) triedSources = triedSources + current.source.key
        recoveryAttempts = 0
        sessions.replace(sessionKey, next)
        load(next, position, resetTries = false, play = play)
    }

    /**
     * The sources the player may move to by itself: after the viewer's own choice, those of the same
     * provider, best first; in "Lecture auto", any, in ranking order. Never more than [MAX_PROVIDER_TRIES]
     * per provider, nor [MAX_AUTO_TRIES] in all for "Lecture auto", in one episode.
     */
    private fun automaticCandidates(request: PlaybackRequest): List<StreamSource> {
        val remaining = SourceFallback.remaining(request, triedSources + request.source.key)
        val ordered = if (request.auto) {
            remaining.filter(::supportsSource)
        } else {
            SourcePick.order(
                remaining.filter { it.providerId == request.source.providerId },
                pickPreference(), sourceMemory::score, sourceMemory::height,
            )
        }
        return ordered.filter { mayTry(request, it) }
    }

    private fun mayTry(request: PlaybackRequest, source: StreamSource): Boolean =
        (automaticTries[source.providerId] ?: 0) < MAX_PROVIDER_TRIES &&
            (!request.auto || automaticTries.values.sum() < MAX_AUTO_TRIES)

    private fun hasAutomaticNext(request: PlaybackRequest) = automaticCandidates(request).isNotEmpty()

    /** Whether "Source suivante" has something left to try. */
    private fun hasUntried(request: PlaybackRequest) =
        SourceFallback.remaining(request, triedSources + request.source.key).any(::supportsSource)

    /**
     * Moves to the next source. [automatic] is the player's own decision, bound by [automaticCandidates].
     * [keepPage] looks for it without touching what is on screen, and leaves it there when none can be
     * prepared.
     */
    private fun fallBack(automatic: Boolean, keepPage: Boolean = false, onFound: () -> Boolean = { true }) {
        val request = _state.value.request ?: return
        if (handedOver || fallbackJob?.isActive == true) return
        if (!keepPage) _state.update { it.copy(error = (it.error ?: PlayerErrorUi("", true)).copy(busy = true)) }
        fallbackJob = viewModelScope.launch {
            val candidates = if (automatic) automaticCandidates(request) else request.alternatives
            val result = SourceFallback.next(
                request.copy(alternatives = candidates),
                triedSources,
                resolve = { candidate ->
                    if (automatic) automaticTries.merge(candidate.providerId, 1, Int::plus)
                    providerManager.resolve(candidate.unresolved ?: candidate)
                },
                allows = { if (automatic) mayTry(request, it) else supportsSource(it) },
            )
            when (result) {
                is FallbackResult.Found -> {
                    // The session now belongs to the next screen: never overwrite it.
                    if (handedOver) return@launch
                    // The viewer's choice is being prepared: the player's own pick gives way.
                    if (automatic && _state.value.switchingSource != null) {
                        // Looked for again if the choice fails: this try is not counted.
                        automaticTries.merge(result.source.providerId, -1, Int::plus)
                        // The ones that could not be prepared stay tried, so as not to be paid for twice.
                        triedSources = triedSources + (result.tried - result.source.key - request.source.key)
                        fallbackOwed = !keepPage
                        giveUpFallback()
                        return@launch
                    }
                    if (!onFound()) return@launch
                    triedSources = result.tried
                    // The search may have added sources meanwhile.
                    val latest = _state.value.request ?: request
                    val position = doubted?.positionMs ?: lastPositionMs
                    val next = SourceFallback.switchTo(pageOf(latest) ?: latest, result.source, position)
                    capturedFrom = null
                    sessions.replace(sessionKey, next)
                    // This job ends here: load() must not cancel it.
                    fallbackJob = null
                    load(next, position, resetTries = false)
                    if (result.source.providerId != request.source.providerId) {
                        announceProvider(result.source.providerId)
                    }
                }
                is FallbackResult.Exhausted -> {
                    triedSources = result.tried
                    if (keepPage) {
                        showNotice(AppStrings.get(Texts.player_no_other_source))
                        return@launch
                    }
                    val message = AppStrings.get(Texts.player_no_other_source) +
                        (result.lastError?.let { " ($it)" } ?: "")
                    val latest = _state.value.request ?: request
                    _state.update {
                        val tooShort = it.error?.tooShort == true
                        it.copy(error = PlayerErrorUi(message, canTryNextSource = hasUntried(latest), tooShort = tooShort))
                    }
                }
            }
        }
    }

    /** The viewer's choice could not be played while what was on screen had failed: the player carries on. */
    private fun payOwedFallback() {
        if (!fallbackOwed) return
        fallbackOwed = false
        if (_state.value.error != null) fallBack(automatic = true)
    }

    private fun giveUpFallback() {
        _state.update {
            val error = it.error ?: return@update it
            val message = error.message.ifEmpty { AppStrings.get(Texts.player_no_other_source) }
            it.copy(error = error.copy(message = message, busy = false))
        }
    }

    private fun announceProvider(providerId: String) =
        showNotice(AppStrings.get(Texts.player_provider_switched, providerName(providerId)))

    private fun providerName(id: String): String = providerManager.provider(id)?.info?.displayName ?: id

    // ------------------------------------------------------------ the sources of the episode

    /**
     * Asks every provider for the sources of the episode, for the in-player panel: they are added to it and
     * to the session's alternatives as they answer. Once per episode, again only if a provider failed.
     */
    fun loadSources() {
        val request = _state.value.request ?: return
        if (handedOver || sourcesComplete || sourcesJob?.isActive == true) return
        val searched = request.episode?.id
        _state.update { it.copy(searchingSources = true) }
        rebuildPanel()
        sourcesJob = viewModelScope.launch {
            try {
                providerManager.streams(request.media, request.season, request.episode).collect { progress ->
                    if (handedOver || _state.value.request?.episode?.id != searched) return@collect
                    searchedProviders = searchedProviders + progress.pendingProviders
                    pendingProviders = progress.pendingProviders
                    failedProviders = progress.failures.keys
                    progress.sources.forEach { foundSources[it.key] = it }
                    addAlternatives(progress.sources)
                    rebuildPanel()
                }
                sourcesComplete = failedProviders.isEmpty()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.warn(TAG, "Sources not searched: ${error::class.java.simpleName}")
            }
            pendingProviders = emptySet()
            _state.update { it.copy(searchingSources = false) }
            rebuildPanel()
        }
    }

    /** Playable sources the session did not know yet, so that the player can move to them too. */
    private fun addAlternatives(found: List<StreamSource>) {
        val request = _state.value.request ?: return
        val known = (listOf(request.source) + request.alternatives).map { it.key }.toSet()
        val added = SourcePick.order(
            found.filter { it.key !in known },
            pickPreference(), sourceMemory::score, sourceMemory::height,
        )
        if (added.isEmpty()) return
        val alternatives = request.alternatives + added
        val updated = request.copy(alternatives = alternatives)
        capturedFrom = capturedFrom?.copy(alternatives = alternatives)
        sessions.get(sessionKey)?.let { sessions.replace(sessionKey, it.copy(alternatives = alternatives)) }
        _state.update {
            it.copy(request = updated, error = it.error?.copy(canTryNextSource = hasUntried(updated)))
        }
    }

    /** Every source known for the episode, as it was before being resolved: the freshest one wins. */
    private fun listedSources(request: PlaybackRequest): List<StreamSource> {
        val listed = mutableMapOf<String, StreamSource>()
        (listOf((pageOf(request) ?: request).source) + request.alternatives)
            .forEach { listed[it.key] = it.unresolved ?: it }
        // The link of a source the viewer has verified is kept: listed afresh, it would need another check.
        listed.putAll(foundSources.filter { (key, found) -> found.manualVerification == null || key !in listed })
        return listed.values.toList()
    }

    private fun rebuildPanel() {
        val request = _state.value.request ?: return
        val groups = PanelModel.groups(
            sources = listedSources(request),
            current = request.source,
            providers = providerManager.allProviders.map { it.id }.filter { it in searchedProviders },
            pending = pendingProviders,
            failed = failedProviders,
            providerName = ::providerName,
            preference = pickPreference(),
            memory = sourceMemory::score,
            playedHeight = sourceMemory::height,
        )
        _state.update { it.copy(sourceGroups = groups) }
    }

    /** Read at each pick and never written: switching changes no setting. */
    private fun pickPreference(): PickPreference {
        val settings = preferences.settings.value
        return PickPreference(settings.preferredAudioLanguage, settings.maxVideoHeight, ::supportsSource)
    }

    private fun recordFailure(source: StreamSource) {
        sourceMemory.recordFailure(source)
        rebuildPanel()
    }

    /** Another episode is being loaded: nothing found, tried or measured for the last one holds. */
    private fun forgetEpisode() {
        sourcesJob?.cancel()
        cancelPendingSwitch()
        foundSources.clear()
        searchedProviders = emptySet()
        pendingProviders = emptySet()
        failedProviders = emptySet()
        sourcesComplete = false
        automaticTries.clear()
        knownDurationMs = 0L
        resumeCheck = null
        leftPositionMs = null
        doubted = null
        _state.update { it.copy(searchingSources = false, previousSource = null) }
    }

    /**
     * The first time the video that replaced another says how long it is: a position that cannot be kept is
     * dropped, and a different length is reported. True when the video was sent back to its start.
     */
    private fun checkResume(durationMs: Long): Boolean {
        val check = resumeCheck ?: return false
        if (!PlaybackFormatting.isKnownDuration(durationMs)) return false
        resumeCheck = null
        val verdict = ResumeCheck.check(check.oldDurationMs, durationMs, check.positionMs)
        val farShorter = check.isFarShorter(durationMs)
        if (verdict == ResumeVerdict.SAME && !farShorter) return false
        val beyondEnd = verdict == ResumeVerdict.BEYOND_END
        showNotice(AppStrings.get(if (beyondEnd) Texts.player_beyond_end else Texts.player_other_length))
        if (!beyondEnd && !farShorter) return false
        doubted = check
        leftPositionMs = check.positionMs
        // Too short to be the title: the source is held to have failed.
        if (farShorter && isValidated()) _state.value.request?.let { recordFailure(it.source) }
        // The way back, also after a change the player decided by itself.
        _state.update { state ->
            val left = check.left?.takeUnless { it.sameAs(state.request!!.source) }
            state.copy(previousSource = state.previousSource ?: left)
        }
        if (!beyondEnd) return false
        lastPositionMs = 0L
        // A web page starts where it can by itself: only the native player is to be moved.
        if (nativePositionMs != null) jumpTo(0L)
        return true
    }

    /** For web embeds: report that the embedded page failed (timeout, crash). */
    fun reportEmbedFailure(message: String, sourceAtFault: Boolean = true) {
        val request = _state.value.request ?: return
        val online = isOnline()
        // Not held against the source when this computer is what cannot show it.
        if (sourceAtFault && isValidated() && !hasStarted(request)) recordFailure(request.source)
        _state.update { it.copy(error = PlayerErrorUi(message, hasUntried(request))) }
        // A dead embed is skipped on its own: the viewer should not have to press "Source suivante" ten times.
        if (hasAutomaticNext(request) && online) {
            showNotice(AppStrings.get(Texts.player_source_unavailable_next))
            fallBack(automatic = true)
        }
    }

    /**
     * "Lecture auto": the embedded page loaded but no video ever showed in it. Unlike [reportEmbedFailure]
     * this never replaces the page by an error: with nothing else to try, the page stays usable.
     */
    fun skipSilentEmbed(stillSilent: () -> Boolean = { true }) {
        val request = _state.value.request ?: return
        if (!request.auto || handedOver || _state.value.error != null || !isOnline()) return
        if (!hasAutomaticNext(request)) return
        if (hasStarted(request) || retriedSource == startedKey(request)) return
        // The page may only be waiting for a click: it is dropped once there is something to replace it.
        fallBack(automatic = true, keepPage = true) {
            // Preparing the next source takes a moment: the viewer may have started this page meanwhile.
            stillSilent().also { silent ->
                if (silent) {
                    if (isValidated()) recordFailure(request.source)
                    showNotice(AppStrings.get(Texts.player_source_wont_start))
                }
            }
        }
    }

    /** The embedded page played its video long enough to count as working. */
    fun recordEmbedSuccess() {
        val request = _state.value.request ?: return
        if (request.source.kind != StreamKind.WEB_EMBED) return
        if (doubted?.isFarShorter(lastDurationMs) == true) return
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
        checkResume(playback.durationMs)
        // What the page has played, its jumps (a resume, a seek) left out.
        val advancedMs = playback.positionMs - lastPositionMs
        if (playback.isPlaying && advancedMs in 1..PAGE_REPORT_MAX_STEP_MS) playedMs += advancedMs
        lastPositionMs = playback.positionMs.coerceAtLeast(0L)
        lastDurationMs = playback.durationMs
        // A minute into the video stands for a minute of it; a far shorter one is judged on what was played.
        if (lastPositionMs >= ACCEPTED_AFTER_MS) accept(playback.durationMs)
        if (doubted == null) knownDurationMs = playback.durationMs
        if (savePolicy.shouldSaveOnTick(clock(), playback.isPlaying, lastPositionMs, lastDurationMs)) {
            saveProgress(forced = false)
        }
    }

    /** An episode's own runtime first: a series' runtime is often missing or an average. */
    private fun runtimeMs(request: PlaybackRequest): Long =
        (request.episode?.durationMinutes ?: request.media.runtimeMinutes)?.coerceAtLeast(0)?.let { it * 60_000L } ?: 0L

    private fun startedKey(request: PlaybackRequest) = "${request.episode?.id}/${request.source.key}"

    private fun hasStarted(request: PlaybackRequest) = startedKey(request) in startedSources

    // ------------------------------------------------------------ episodes

    fun changeEpisode(direction: EpisodeDirection) {
        if (handedOver || episodeJob?.isActive == true) return
        val current = _state.value.request ?: return
        cancelCountdown()
        // A choice still being prepared was for this episode: it must not take over while the next one is found.
        cancelPendingSwitch()
        episodeJob = viewModelScope.launch {
            _state.update { it.copy(episodeBusy = true) }
            val result = if (current.offline) {
                resolveOfflineEpisode(current, direction)
            } else {
                continuation.resolve(current, direction)
            }
            _state.update { it.copy(episodeBusy = false) }
            when (result) {
                is ContinuationResult.Ready -> {
                    saveProgress(forced = true)
                    val moved = result.request.source.providerId != current.source.providerId
                    val next = result.request.copy(announceProvider = moved)
                    sessions.replace(sessionKey, next)
                    val handOver = onEpisodeChanged
                    if (handOver == null) {
                        load(next, next.startPositionMs, resetTries = true)
                    } else {
                        // The session is replaced first so the new view model reads the new episode.
                        retire()
                        handOver(next.season?.id ?: "", next.episode?.id)
                    }
                }
                ContinuationResult.NoEpisode -> showNotice(
                    if (direction == EpisodeDirection.NEXT) AppStrings.get(Texts.player_no_next_episode) else AppStrings.get(Texts.player_no_previous_episode),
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
        if (request.episode?.id != episodeId) {
            forgetEpisode()
            episodeId = request.episode?.id
        } else if (_state.value.request?.source?.key != request.source.key) {
            val left = _state.value.request?.let { (pageOf(it) ?: it).source }
            resumeCheck = Resume(knownDurationMs, startPositionMs, left, runtimeMs(request))
            leftPositionMs = null
            doubted = null
        }
        if (resetTries) triedSources = emptySet()
        savePolicy.reset()
        cancelCountdown()
        lastPositionMs = startPositionMs.coerceAtLeast(0L)
        lastDurationMs = 0L
        fallbackJob?.cancel()
        fallbackOwed = false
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
                previousSource = it.previousSource?.takeUnless { previous -> previous.sameAs(request.source) },
            )
        }
        rebuildPanel()
        onLoadStarting()
        refreshAdjacency(request)
        if (!attached) return
        if (request.announceProvider) {
            announceProvider(request.source.providerId)
            val announced = request.copy(announceProvider = false)
            sessions.replace(sessionKey, announced)
            _state.update { it.copy(request = announced) }
        }

        if (request.source.kind == StreamKind.WEB_EMBED) {
            releasePlayer()
            markEmbedViewed(request)
            return
        }
        if (!StreamMedia.isAllowedUrl(request.source.url, request.source.kind)) {
            releasePlayer()
            showError(AppStrings.get(Texts.player_stream_refused))
            return
        }
        // A source found while the app is in the background waits for the viewer.
        startNative(request.source, lastPositionMs, playNow = play && !stopped, anyQuality = anyQuality)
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
            // A source is not given up while the viewer's own choice is being prepared to replace it.
            while (waitedMs < AUTO_START_TIMEOUT_MS || _state.value.switchingSource != null) {
                delay(TICK_MS)
                if (hasStarted(request)) return@launch
                waitedMs = if (nativePlayWhenReady == true) waitedMs + TICK_MS else 0L
            }
            val state = _state.value
            if (handedOver || state.error != null || !isOnline()) return@launch
            if (state.request?.source?.key != request.source.key) return@launch
            // Read from the state: its alternatives may have grown since it started.
            if (!hasAutomaticNext(state.request)) return@launch
            if (isValidated()) recordFailure(request.source)
            showNotice(AppStrings.get(Texts.player_source_wont_start))
            // Given up: it must neither start late over the next one nor raise errors of its own.
            tickerJob?.cancel()
            releasePlayer()
            fallBack(automatic = true)
        }
    }

    /** Stops the ticker and releases the native player, if there is one. */
    protected fun releasePlayer() {
        tickerJob?.cancel()
        releaseNative()
    }

    protected fun startTicker() {
        tickerJob?.cancel()
        tickerJob = viewModelScope.launch {
            while (isActive) {
                val position = (nativePositionMs ?: break).coerceAtLeast(0L)
                val duration = nativeDurationMs ?: 0L
                val playing = nativePlaying == true
                val healthy = _state.value.error == null && !nativeIdle
                if (healthy && playing) {
                    playedMs += TICK_MS
                    if (playedMs >= PlaybackRecovery.RECOVERED_AFTER_MS) recoveryAttempts = 0
                    if (playedMs >= ACCEPTED_AFTER_MS) accept(duration)
                    if (!successRecorded && playedMs >= SUCCESS_AFTER_MS && doubted?.isFarShorter(duration) != true) {
                        successRecorded = true
                        _state.value.request?.source?.let { source ->
                            sourceMemory.recordSuccess(source)
                            nativeBestHeight()?.let { sourceMemory.recordHeight(source, it) }
                        }
                    }
                }
                if (healthy && !checkResume(duration)) {
                    lastPositionMs = position
                    if (PlaybackFormatting.isKnownDuration(duration)) {
                        lastDurationMs = duration
                        if (doubted == null) knownDurationMs = duration
                    }
                    _state.update { it.copy(positionMs = position, durationMs = duration.coerceAtLeast(0L)) }
                    if (savePolicy.shouldSaveOnTick(clock(), playing, position, duration)) {
                        saveProgress(forced = false)
                    }
                }
                delay(TICK_MS)
            }
        }
    }

    private fun onEnded() {
        val duration = nativeDurationMs ?: 0L
        // The end of a placeholder finishes nothing: no progress, no next episode, no end screen.
        doubted?.let {
            if (it.isFarShorter(duration)) showTooShort()
            return
        }
        if (PlaybackFormatting.isKnownDuration(duration)) {
            lastPositionMs = duration
            lastDurationMs = duration
            knownDurationMs = duration
        }
        saveProgress(forced = true)
        if (preferences.settings.value.autoplayNextEpisode && _state.value.hasNext) startCountdown()
    }

    private fun showTooShort() {
        val request = _state.value.request ?: return
        val error = PlayerErrorUi(AppStrings.get(Texts.player_too_short), hasUntried(request), tooShort = true)
        // An end reported again keeps what is shown, and what is being done about it.
        _state.update { state ->
            state.copy(isEnded = false, isBuffering = false, error = state.error?.takeIf { it.tooShort } ?: error)
        }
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
            val previous: Boolean
            val next: Boolean
            if (request.offline) {
                // Offline: only the downloaded episodes of the same title count, never the providers.
                previous = offlineAdjacent(request, EpisodeDirection.PREVIOUS) != null
                next = offlineAdjacent(request, EpisodeDirection.NEXT) != null
            } else {
                previous = continuation.adjacentEpisode(request, EpisodeDirection.PREVIOUS) != null
                next = continuation.adjacentEpisode(request, EpisodeDirection.NEXT) != null
            }
            _state.update { it.copy(hasPrevious = previous, hasNext = next) }
        }
    }

    /** The downloaded episode before/after [current], from the downloads table only. */
    private suspend fun offlineAdjacent(current: PlaybackRequest, direction: EpisodeDirection): DownloadItem? {
        if (current.episode == null) return null
        val id = DownloadRepository.downloadId(current.media.id, current.season?.id, current.episode.id)
        return downloads.adjacentCompleted(id, direction)
    }

    /**
     * Next/previous inside a downloaded title: loads the adjacent downloaded episode from its stored
     * payload, resuming at its saved position. No provider is asked and no network is used.
     */
    private suspend fun resolveOfflineEpisode(current: PlaybackRequest, direction: EpisodeDirection): ContinuationResult {
        val target = offlineAdjacent(current, direction) ?: return ContinuationResult.NoEpisode
        val position = library.progress(current.media.id, target.seasonNumber, target.episodeNumber)?.resumePositionMs ?: 0L
        val request = downloads.playbackRequest(target.id, position)
            ?: return ContinuationResult.Unavailable(AppStrings.get(Texts.no_source_for_episode, target.episodeNumber ?: 0))
        return ContinuationResult.Ready(request)
    }

    private fun showError(message: String) {
        val request = _state.value.request
        val canTryNext = request != null && hasUntried(request)
        _state.update { it.copy(error = PlayerErrorUi(message, canTryNext), isBuffering = false) }
    }

    protected fun showNotice(message: String) {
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
        if (handedOver || doubted != null) return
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
                AppLog.warn(TAG, "Progress not saved: ${error::class.java.simpleName}")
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
                AppLog.warn(TAG, "Viewed marker not saved: ${error::class.java.simpleName}")
            }
        }
    }

    companion object {
        private const val TAG = "DarkFlixPlayer"
        private const val TICK_MS = 500L
        private const val NOTICE_MS = 4_000L

        /** Sources the player tries by itself within one provider, and in all in "Lecture auto". */
        private const val MAX_PROVIDER_TRIES = 3
        private const val MAX_AUTO_TRIES = 6

        /** "Lecture auto" gives a source this long to show a picture before moving on. */
        const val AUTO_START_TIMEOUT_MS = 15_000L

        /** A shorter video played this long is accepted by the viewer, and saved from then on. */
        private const val ACCEPTED_AFTER_MS = 60_000L

        /** A video that looks too short to be the title is accepted only once played this long. */
        private const val FAR_SHORTER_ACCEPTED_AFTER_MS = 5 * 60_000L

        /** A page reports about every second: a longer step is a jump in its video, not play. */
        private const val PAGE_REPORT_MAX_STEP_MS = 5_000L

        /** Playing this long counts as "this source works". */
        private const val SUCCESS_AFTER_MS = 10_000L
        const val AUTOPLAY_COUNTDOWN_SECONDS = 10
    }
}
