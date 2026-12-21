package com.darkflix.tv.ui.player

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.os.Build
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.darkflix.tv.playback.AudioEnhancerMode
import com.darkflix.tv.playback.AudioEnhancerProfile
import com.darkflix.tv.playback.AudioEnhancerProfiles
import com.darkflix.tv.playback.AudioEnhancerSettings

@UnstableApi
@Composable
internal fun AudioEnhancementEffect(
    player: ExoPlayer?,
    mode: AudioEnhancerMode,
    custom: AudioEnhancerSettings,
) {
    val profile = AudioEnhancerProfiles.profile(mode, custom)
    val controller = remember(player) { AudioEffectController() }
    DisposableEffect(player, controller) {
        if (player != null) controller.attach(player, profile)
        onDispose { controller.release() }
    }
    SideEffect {
        if (player != null) controller.apply(profile)
    }
}

@UnstableApi
private class AudioEffectController {
    private var player: ExoPlayer? = null
    private var listener: Player.Listener? = null
    private var sessionId = C.AUDIO_SESSION_ID_UNSET
    private var profile = AudioEnhancerProfiles.profile(AudioEnhancerMode.OFF, AudioEnhancerSettings())
    private var equalizer: Equalizer? = null
    private var releaseDynamics: (() -> Unit)? = null

    fun attach(player: ExoPlayer, initialProfile: AudioEnhancerProfile) {
        this.player = player
        profile = initialProfile
        listener = object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                connect(audioSessionId)
            }
        }.also(player::addListener)
        connect(player.audioSessionId)
    }

    fun apply(next: AudioEnhancerProfile) {
        if (profile == next) return
        profile = next
        if (player != null) connect(sessionId)
    }

    fun release() {
        listener?.let { player?.removeListener(it) }
        listener = null
        player = null
        releaseEffects()
        sessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun connect(id: Int) {
        releaseEffects()
        sessionId = id
        val hasEqualizerChange = profile.bassDb != 0f || profile.midDb != 0f || profile.trebleDb != 0f
        val hasCompression = profile.compressorRatio > 1f
        if (id == C.AUDIO_SESSION_ID_UNSET || (!hasEqualizerChange && !hasCompression)) {
            return
        }
        // Boosts are only kept in full when a limiter is running behind them (Android 9+, DynamicsProcessing).
        var limited = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && (hasCompression || AudioEnhancerProfiles.hasBoost(profile))) {
            try {
                val effect = Api28DynamicsProcessing(id, profile)
                releaseDynamics = effect::release
                limited = true
            } catch (error: RuntimeException) {
                Log.w(TAG, "Dynamics processing unavailable for the current audio session", error)
                releaseDynamics = null
            }
        }
        val equalizerProfile = if (limited) profile else AudioEnhancerProfiles.withoutLimiter(profile)
        if (hasEqualizerChange) {
            try {
                val effect = Equalizer(0, id)
                try {
                    applyEqualizer(effect, equalizerProfile)
                    effect.enabled = true
                    equalizer = effect
                } catch (error: RuntimeException) {
                    safelyRelease(effect, "equalizer")
                    throw error
                }
            } catch (error: RuntimeException) {
                Log.w(TAG, "Equalizer unavailable for the current audio session", error)
            }
        }
    }

    private fun applyEqualizer(effect: Equalizer, profile: AudioEnhancerProfile) {
        val range = effect.bandLevelRange
        val bands = effect.numberOfBands.toInt()
        for (index in 0 until bands) {
            val centerHz = effect.getCenterFreq(index.toShort()) / 1_000
            val gainDb = when {
                centerHz <= 250 -> profile.bassDb
                centerHz <= 4_000 -> profile.midDb
                else -> profile.trebleDb
            }
            val level = (gainDb * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt()).toShort()
            effect.setBandLevel(index.toShort(), level)
        }
    }

    private fun releaseEffects() {
        equalizer?.let { safelyRelease(it, "equalizer") }
        equalizer = null
        try {
            releaseDynamics?.invoke()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not release dynamics processing for the current audio session", error)
        }
        releaseDynamics = null
    }

    private fun safelyRelease(effect: android.media.audiofx.AudioEffect, name: String) {
        try {
            effect.release()
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not release $name for the current audio session", error)
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
    private class Api28DynamicsProcessing(audioSessionId: Int, profile: AudioEnhancerProfile) {
        private val effect: DynamicsProcessing

        init {
            val created = DynamicsProcessing(
                0,
                audioSessionId,
                DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION,
                    2,
                    false,
                    0,
                    true,
                    1,
                    false,
                    0,
                    true,
                ).setMbcAllChannelsTo(
                    DynamicsProcessing.Mbc(true, true, 1).apply {
                        setBand(
                            0,
                            DynamicsProcessing.MbcBand(
                                true,
                                18_000f,
                                profile.attackMs,
                                profile.releaseMs,
                                profile.compressorRatio,
                                profile.compressorThresholdDb,
                                6f,
                                -90f,
                                1f,
                                0f,
                                0f,
                            ),
                        )
                    },
                ).setLimiterAllChannelsTo(
                    // Catches peaks pushed over full scale by the equaliser's boost (about -1 dBFS ceiling).
                    DynamicsProcessing.Limiter(true, true, 0, 1f, 60f, 10f, -1f, 0f),
                ).build(),
            )
            try {
                created.enabled = true
            } catch (error: RuntimeException) {
                try {
                    created.release()
                } catch (releaseError: RuntimeException) {
                    error.addSuppressed(releaseError)
                }
                throw error
            }
            effect = created
        }

        fun release() {
            effect.release()
        }
    }

    private companion object {
        const val TAG = "DarkFlixAudioEffect"
    }
}
