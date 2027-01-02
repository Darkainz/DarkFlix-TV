package com.darkflix.tv.desktop.playback

import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.AppContainer
import com.darkflix.tv.playback.PlaybackErrors
import com.darkflix.tv.provider.StreamKind
import com.darkflix.tv.provider.StreamSource
import com.darkflix.tv.provider.SubtitleTrack
import com.darkflix.tv.ui.player.PlaybackController
import com.darkflix.tv.playback.PlaybackFormatting
import com.darkflix.tv.playback.key
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The audio tracks of the stream played and the name of the one heard. */
data class AudioChoices(val options: List<AudioOption> = emptyList(), val selected: String? = null)

/** A subtitle the viewer can pick: [url] is the relay's address, never the provider's. */
data class LocalSubtitle(val url: String, val language: String, val label: String)

/**
 * The Windows side of [PlaybackController]: the native player reads every stream through [relay], which adds
 * the headers the host expects and tells why it refused.
 */
class DesktopPlayerViewModel(
    sessionKey: String,
    private val container: AppContainer,
    val engine: NativeEngine,
    private val relay: StreamRelay,
    private val engineScope: CoroutineScope = MainScope(),
) : PlaybackController(
    sessionKey,
    container.playbackSessions,
    container.providerManager,
    container.library,
    container.playerPreferences,
    container.applicationScope,
    null,
    System::currentTimeMillis,
    container.sourceMemory,
    container::isOnline,
    container::isNetworkValidated,
) {
    private val localSubtitles = MutableStateFlow<List<LocalSubtitle>>(emptyList())
    val subtitles: StateFlow<List<LocalSubtitle>> = localSubtitles.asStateFlow()
    private val selected = MutableStateFlow<LocalSubtitle?>(null)
    val subtitle: StateFlow<LocalSubtitle?> = selected.asStateFlow()

    /** The status the relay got for the stream being played, when the host refused it. */
    @Volatile
    private var refusal: Int? = null
    @Volatile
    private var load = 0
    private var stallJob: Job? = null
    private var startJob: Job? = null
    private var bufferJob: Job? = null

    /** The stream has shown it can play: from then on, waiting for data is a stall, not a start. */
    private var started = false

    /**
     * The quality picked in the player, null for automatic. For as long as the player is open it replaces the
     * setting's maximum, on the next episodes and sources too: the relay picks among what each one offers.
     */
    private var chosenQuality: Int? = null
    private var qualityChosen = false

    private var chosenAudio: String? = null
    /** Where [chosenAudio] was picked: elsewhere the same name may be another language. */
    private var chosenAudioOn: String? = null
    /** The subtitle heard before the stream was reopened, to be put back. */
    private var keptSubtitle: LocalSubtitle? = null
    private var reopening = false
    private val audioTracks = MutableStateFlow(AudioChoices())
    /** The audio tracks of a stream that offers several, known from its playlist. */
    val audios: StateFlow<AudioChoices> = audioTracks.asStateFlow()

    private val level = MutableStateFlow(1f)
    /** Loudness of the native player, from 0 to 1. */
    val volume: StateFlow<Float> = level.asStateFlow()

    init {
        relay.onRefused = ::onRefusal
        relay.onQualities = ::onQualities
        relay.onAudios = ::onAudios
        engine.listener = object : NativeEngine.Listener {
            override fun onState(buffering: Boolean, idle: Boolean, ended: Boolean, ready: Boolean, durationMs: Long) {
                if (ready && durationMs > 0L) {
                    startJob?.cancel()
                    started = true
                }
                if (!buffering) bufferJob?.cancel() else if (started) watchBuffering()
                onNativeState(buffering, idle, ended, ready, durationMs)
            }

            override fun onPlaying(isPlaying: Boolean, pausedByViewer: Boolean) {
                if (isPlaying) startJob?.cancel()
                onNativePlayingChanged(isPlaying, pausedByViewer)
            }

            override fun onError(errorCode: Int) {
                startJob?.cancel()
                stallJob?.cancel()
                bufferJob?.cancel()
                rememberPosition(engine.positionMs ?: 0L)
                // The engine stops reporting on an error: the screen must not go on as if it played.
                _state.update { it.copy(isPlaying = false) }
                val status = refusal
                onNativeFailure(if (status != null) PlaybackErrors.ERROR_CODE_IO_BAD_HTTP_STATUS else errorCode, status)
            }
        }
    }

    /**
     * Called from the relay's threads. A player may wait for ever on a refused stream instead of failing:
     * it is then treated as failed. Further refusals do not restart the wait.
     */
    private fun onRefusal(status: Int) {
        val refused = load
        viewModelScope.launch {
            if (refused != load) return@launch
            refusal = status
            if (stallJob?.isActive == true) return@launch
            stallJob = viewModelScope.launch {
                delay(STALL_MS)
                if (!state.value.isBuffering || engine.idle) return@launch
                rememberPosition(engine.positionMs ?: 0L)
                // The host may answer again: it must not play on behind the error or over the next source.
                releasePlayer()
                onNativeFailure(PlaybackErrors.ERROR_CODE_IO_BAD_HTTP_STATUS, status)
            }
        }
    }

    /**
     * A player may open a stream and wait for ever, without a picture or an error: after [START_TIMEOUT_MS]
     * of that, it is a timeout and the shared rules take over. A pause, the viewer's or the minimised
     * window's, is not waiting.
     */
    private fun awaitStart() {
        val opened = load
        startJob = viewModelScope.launch {
            var waitedMs = 0L
            while (waitedMs < START_TIMEOUT_MS) {
                delay(START_CHECK_MS)
                waitedMs = if (engine.playWhenReady == true) waitedMs + START_CHECK_MS else 0L
            }
            if (opened != load) return@launch
            rememberPosition(engine.positionMs ?: 0L)
            // Given up: it must not start late behind the error or over the next source.
            releasePlayer()
            onNativeFailure(PlaybackErrors.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null)
        }
    }

    /**
     * A network lost during playback leaves the player waiting for ever, with neither a picture nor an error:
     * after [BUFFER_TIMEOUT_MS] without moving it is a timeout, and the viewer is told.
     */
    private fun watchBuffering() {
        if (bufferJob?.isActive == true) return
        val opened = load
        bufferJob = viewModelScope.launch {
            var waitedMs = 0L
            var at = engine.positionMs
            while (waitedMs < BUFFER_TIMEOUT_MS) {
                delay(START_CHECK_MS)
                val now = engine.positionMs
                waitedMs = if (engine.playWhenReady == true && now == at) waitedMs + START_CHECK_MS else 0L
                at = now
            }
            if (opened != load) return@launch
            rememberPosition(engine.positionMs ?: 0L)
            releasePlayer()
            onNativeFailure(PlaybackErrors.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT, null)
        }
    }

    /** Called from the relay's threads with what the stream offers. */
    private fun onQualities(heights: List<Int>) {
        val offering = load
        viewModelScope.launch {
            if (offering != load) return@launch
            _state.update { it.copy(qualities = heights, selectedQuality = pickHeight(heights, relay.maxHeight)) }
        }
    }

    /** Plays the same stream at [height], or automatically when null, from where it is. */
    fun selectQuality(height: Int?) {
        // Behind an error message there is no picture: the stream would be heard and not seen.
        if (state.value.error != null || engine.idle) return
        val source = state.value.request?.source ?: return
        val position = engine.positionMs ?: return
        if (height == state.value.selectedQuality) return
        chosenQuality = height
        qualityChosen = true
        _state.update { it.copy(selectedQuality = height) }
        reopen(source, position)
    }

    private fun onAudios(options: List<AudioOption>, served: String) {
        val offering = load
        viewModelScope.launch {
            if (offering == load) audioTracks.value = AudioChoices(options, served)
        }
    }

    /** Plays the same stream with [option], from where it is; its language is preferred from then on. */
    fun selectAudio(option: AudioOption) {
        if (state.value.error != null || engine.idle) return
        val source = state.value.request?.source ?: return
        val position = engine.positionMs ?: return
        if (option.name == audios.value.selected) return
        chosenAudio = option.name
        chosenAudioOn = placeOf(source)
        PlaybackFormatting.normalizeLanguage(option.language)?.let { language ->
            preferences.update { it.copy(preferredAudioLanguage = language) }
        }
        reopen(source, position)
    }

    /** The source and episode, which a renewed link does not change. */
    private fun placeOf(source: StreamSource) = "${source.key}|${state.value.request?.episode?.id}"

    private fun reopen(source: StreamSource, position: Long) {
        // A video that has ended stays ended: playing again would count down to the next one.
        val play = !state.value.isEnded && (engine.playWhenReady ?: true)
        rememberPosition(position)
        cancelCountdown()
        // The engine says "playing" again only if the new stream moves.
        _state.update { it.copy(isBuffering = true, isPlaying = false, durationMs = 0L) }
        keptSubtitle = subtitle.value
        reopening = true
        startNative(source, position, play, anyQuality = false)
        reopening = false
    }

    fun setVolume(volume: Float) {
        level.value = volume.coerceIn(0f, 1f)
        engine.setVolume(level.value)
        if (volume > 0f && state.value.isMuted) toggleMute()
    }

    override fun supportsSource(source: StreamSource) = canPlay(source)

    override val nativePositionMs: Long? get() = engine.positionMs
    override val nativeDurationMs: Long? get() = engine.durationMs
    override val nativePlaying: Boolean? get() = engine.isPlaying
    override val nativePlayWhenReady: Boolean? get() = engine.playWhenReady
    override val nativeEnded: Boolean get() = engine.ended
    override val nativeIdle: Boolean get() = engine.idle

    override fun playNative() = engine.play()
    override fun pauseNative() = engine.pause()
    override fun seekNative(positionMs: Long) = engine.seekTo(positionMs)
    override fun setNativeMuted(muted: Boolean) = engine.setMuted(muted)
    override fun setNativeSpeed(speed: Float) = engine.setSpeed(speed)
    override fun nativeBestHeight(): Int? = engine.videoHeight

    override fun startNative(source: StreamSource, positionMs: Long, playNow: Boolean, anyQuality: Boolean) {
        load++
        stallJob?.cancel()
        startJob?.cancel()
        bufferJob?.cancel()
        started = false
        refusal = null
        relay.clear()
        audioTracks.value = AudioChoices()
        relay.audioName = chosenAudio.takeIf { placeOf(source) == chosenAudioOn }
        relay.audioLanguage = preferences.settings.value.preferredAudioLanguage
        relay.maxHeight = when {
            anyQuality -> null
            qualityChosen -> chosenQuality
            else -> preferences.settings.value.maxVideoHeight
        }
        val address = if (!canPlay(source)) null else runCatching {
            relay.register(source.url, headersFor(source), source.kind == StreamKind.HLS, fromViewersServer(source))
        }.getOrNull()
        if (address == null) {
            engine.release()
            // Windows cannot play it: said after load() is over, so the next source is not started inside it.
            val failed = load
            viewModelScope.launch {
                if (failed == load) onNativeFailure(PlaybackErrors.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, null)
            }
            return
        }
        engine.open(address, positionMs, playNow)
        offerSubtitles(source)
        awaitStart()
    }

    private fun offerSubtitles(source: StreamSource) {
        localSubtitles.value = source.subtitles.mapNotNull { track -> local(source, track) }
        val settings = preferences.settings.value
        val wanted = if (!settings.subtitlesEnabled) null else {
            localSubtitles.value.firstOrNull { it.language == settings.preferredSubtitleLanguage }
        }
        val kept = keptSubtitle.takeIf { reopening }
        selectSubtitle(
            if (!reopening) wanted
            else localSubtitles.value.firstOrNull { it.label == kept?.label && it.language == kept?.language },
        )
    }

    private fun local(source: StreamSource, track: SubtitleTrack): LocalSubtitle? = runCatching {
        relay.registerSubtitle(track.url, headersFor(source), fromViewersServer(source))
    }.getOrNull()?.let { LocalSubtitle(it, track.language, track.label) }

    /** The relay adds nothing of its own, and several hosts refuse a request without a browser's name. */
    private fun headersFor(source: StreamSource): Map<String, String> =
        if (source.headers.keys.any { it.equals("User-Agent", ignoreCase = true) }) source.headers
        else source.headers + ("User-Agent" to USER_AGENT)

    /** Only a server the viewer set up themselves may be on the local network. */
    private fun fromViewersServer(source: StreamSource) = source.providerId == JELLYFIN_ID

    fun selectSubtitle(track: LocalSubtitle?) {
        selected.value = track
        onSubtitleSelected(track)
    }

    /** The viewer's own choice, kept for the next videos as on Android. */
    fun chooseSubtitle(track: LocalSubtitle?) {
        preferences.update {
            it.copy(
                subtitlesEnabled = track != null,
                preferredSubtitleLanguage = track?.language?.takeIf(String::isNotBlank) ?: it.preferredSubtitleLanguage,
            )
        }
        selectSubtitle(track)
    }

    /** Set by the screen's engine; the fake engine of the tests has no subtitles. */
    var onSubtitleSelected: (LocalSubtitle?) -> Unit = {}

    override fun releaseNative() {
        load++
        stallJob?.cancel()
        startJob?.cancel()
        bufferJob?.cancel()
        engine.release()
        relay.clear()
        // A web page may take over: the tracks of the stream left are not its own.
        audioTracks.value = AudioChoices()
    }

    override fun onCleared() {
        super.onCleared()
        relay.onRefused = null
        relay.onQualities = null
        relay.onAudios = null
        engine.listener = null
        engineScope.cancel()
        (relay as? AutoCloseable)?.close()
    }

    companion object {
        /** Media Foundation reads no DASH, and this app has no screen for a check the viewer must pass. */
        fun canPlay(source: StreamSource): Boolean = source.kind != StreamKind.DASH && source.manualVerification == null

        private const val JELLYFIN_ID = "jellyfin"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/145.0.0.0 Safari/537.36"
        private const val STALL_MS = 8_000L
        const val START_TIMEOUT_MS = 30_000L
        const val BUFFER_TIMEOUT_MS = 30_000L
        private const val START_CHECK_MS = 1_000L
    }
}
