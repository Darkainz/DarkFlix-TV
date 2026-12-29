package com.darkflix.tv.desktop.playback

import dev.nucleusframework.mediaplayer.InitialPlayerState
import dev.nucleusframework.mediaplayer.SubtitleTrack
import dev.nucleusframework.mediaplayer.VideoPlayerError
import dev.nucleusframework.mediaplayer.VideoPlayerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * [NativeEngine] over the Nucleus player, which is created by the screen: what is asked before it is
 * [bind]ed is applied then. The player is read a few times a second, which also covers the values it does
 * not announce.
 */
class NucleusEngine(private val scope: CoroutineScope) : NativeEngine {
    override var listener: NativeEngine.Listener? = null

    private var player: VideoPlayerState? = null
    private var opened: String? = null
    private var pendingSeekMs = 0L
    private var wantsPlay = false
    private var muted = false
    private var speed = 1f
    private var volume = 1f
    private var subtitle: SubtitleTrack? = null
    private var poll: Job? = null

    override var ended = false
        private set
    override var idle = false
        private set

    override val positionMs: Long?
        get() {
            if (opened == null) return null
            if (pendingSeekMs > 0L) return pendingSeekMs
            return player?.playback?.positionMs?.coerceAtLeast(0L) ?: 0L
        }
    override val durationMs: Long? get() = if (opened == null) null else player?.playback?.durationMs?.coerceAtLeast(0L) ?: 0L
    override val isPlaying: Boolean? get() = if (opened == null) null else player?.let(::moving) == true
    override val playWhenReady: Boolean? get() = if (opened == null) null else wantsPlay
    override val videoHeight: Int? get() = player?.playback?.videoHeight?.takeIf { it > 0 }

    fun bind(state: VideoPlayerState) {
        player = state
        state.onPlaybackEnded = {
            ended = true
            report(state)
        }
        load(state)
    }

    fun unbind(state: VideoPlayerState) {
        if (player !== state) return
        // Keeps the place, so a player created again starts there.
        if (opened != null) pendingSeekMs = positionMs ?: 0L
        poll?.cancel()
        state.onPlaybackEnded = {}
        player = null
    }

    override fun open(url: String, positionMs: Long, playNow: Boolean) {
        opened = url
        pendingSeekMs = positionMs.coerceAtLeast(0L)
        wantsPlay = playNow
        ended = false
        idle = false
        subtitle = null
        player?.let(::load)
    }

    private fun load(state: VideoPlayerState) {
        val url = opened ?: return
        state.clearError()
        state.openUri(url, if (wantsPlay) InitialPlayerState.PLAY else InitialPlayerState.PAUSE)
        state.volume = if (muted) 0f else volume
        state.playbackSpeed = speed
        subtitle?.let(state::selectSubtitleTrack)
        watch(state)
    }

    private fun watch(state: VideoPlayerState) {
        poll?.cancel()
        reported = null
        forgetMovement()
        poll = scope.launch {
            var failed = false
            var wasPlaying = false
            while (isActive) {
                delay(POLL_MS)
                noteMovement(state)
                val error = state.error
                if (error != null) {
                    if (!failed) {
                        failed = true
                        idle = true
                        report(state)
                        listener?.onError(codeOf(error))
                    }
                    continue
                }
                // Said before the kept position is applied: a video too short for it has it moved back to the
                // start (see ResumeCheck), so that the player is never sent past its end.
                report(state)
                if (pendingSeekMs > 0L && state.hasMedia && !loading(state) && state.playback.durationMs > 0L) {
                    state.playback.seekToMillis(pendingSeekMs)
                    pendingSeekMs = 0L
                }
                val playing = moving(state)
                if (playing != wasPlaying) {
                    wasPlaying = playing
                    listener?.onPlaying(playing, pausedByViewer = !playing && !wantsPlay && state.hasMedia)
                }
            }
        }
    }

    /** Only changes are told: a video said to have ended again would restart the next-episode countdown. */
    // On Windows the library may keep saying "loading" all through a stream that plays: once the position
    // has moved, only a playing video that stops moving counts as loading.
    private var lastPositionMs = -1L
    private var stillPolls = 0
    private var loadingIsStale = false

    private fun forgetMovement() {
        lastPositionMs = -1L
        stillPolls = 0
        loadingIsStale = false
    }

    private fun noteMovement(state: VideoPlayerState) {
        val position = state.playback.positionMs
        val moved = lastPositionMs >= 0L && position != lastPositionMs
        lastPositionMs = position
        stillPolls = if (moved) 0 else stillPolls + 1
        when {
            !state.isLoading -> loadingIsStale = false
            moved -> loadingIsStale = true
            state.isPlaying && stillPolls >= STILL_POLLS -> loadingIsStale = false
        }
    }

    private fun loading(state: VideoPlayerState) = state.isLoading && !loadingIsStale

    /** The library's "playing" is the intent: a video waiting for its data does not move. */
    private fun moving(state: VideoPlayerState) = state.isPlaying && state.hasMedia && !loading(state)

    private fun report(state: VideoPlayerState) {
        val now = Report(
            buffering = !idle && !ended && (!state.hasMedia || loading(state)),
            idle = idle,
            ended = ended,
            ready = state.hasMedia && !loading(state),
            durationMs = state.playback.durationMs.coerceAtLeast(0L),
        )
        if (now == reported) return
        reported = now
        listener?.onState(now.buffering, now.idle, now.ended, now.ready, now.durationMs)
    }

    private data class Report(val buffering: Boolean, val idle: Boolean, val ended: Boolean, val ready: Boolean, val durationMs: Long)
    private var reported: Report? = null

    private fun codeOf(error: VideoPlayerError): Int = when (error) {
        is VideoPlayerError.NetworkError -> EngineFailure.NETWORK
        is VideoPlayerError.SourceError -> EngineFailure.SOURCE
        is VideoPlayerError.CodecError -> EngineFailure.CODEC
        else -> EngineFailure.UNKNOWN
    }.errorCode

    override fun play() {
        wantsPlay = true
        player?.play()
    }

    override fun pause() {
        wantsPlay = false
        player?.pause()
    }

    override fun seekTo(positionMs: Long) {
        ended = false
        forgetMovement()
        val state = player
        if (state == null || pendingSeekMs > 0L) pendingSeekMs = positionMs else state.playback.seekToMillis(positionMs)
    }

    override fun setMuted(muted: Boolean) {
        this.muted = muted
        player?.volume = if (muted) 0f else volume
    }

    override fun setVolume(volume: Float) {
        this.volume = volume
        if (!muted) player?.volume = volume
    }

    override fun setSpeed(speed: Float) {
        this.speed = speed
        player?.playbackSpeed = speed
    }

    fun setSubtitle(track: SubtitleTrack?) {
        subtitle = track
        val state = player ?: return
        if (track == null) state.disableSubtitles() else state.selectSubtitleTrack(track)
    }

    override fun release() {
        poll?.cancel()
        opened = null
        pendingSeekMs = 0L
        ended = false
        idle = false
        player?.stop()
    }

    private companion object {
        const val POLL_MS = 250L
        /** Polls without movement, about a second and a half, before a playing video counts as stalled. */
        private const val STILL_POLLS = 6
    }
}
