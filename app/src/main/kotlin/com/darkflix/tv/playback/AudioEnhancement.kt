package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.annotation.StringRes

/** Native audio effects are best-effort: their availability depends on the Android TV audio engine. */
enum class AudioEnhancerMode(@param:StringRes private val labelRes: Int) {
    OFF(R.string.audio_mode_off),
    CINEMA(R.string.audio_mode_cinema),
    MUSIC(R.string.audio_mode_music),
    DIALOGUE(R.string.audio_mode_dialogue),
    CUSTOM(R.string.audio_mode_custom),
    ;

    val label: String get() = AppStrings.get(labelRes)
}

data class AudioEnhancerSettings(
    val bassDb: Float = 0f,
    val midDb: Float = 0f,
    val trebleDb: Float = 0f,
    val compressorThresholdDb: Float = -20f,
    val compressorRatio: Float = 1f,
) {
    fun bounded(): AudioEnhancerSettings = copy(
        bassDb = bassDb.coerceIn(MIN_BAND_DB, MAX_BAND_DB),
        midDb = midDb.coerceIn(MIN_BAND_DB, MAX_BAND_DB),
        trebleDb = trebleDb.coerceIn(MIN_BAND_DB, MAX_BAND_DB),
        compressorThresholdDb = compressorThresholdDb.coerceIn(-40f, 0f),
        compressorRatio = compressorRatio.coerceIn(1f, 8f),
    )

    companion object {
        const val MIN_BAND_DB = -10f
        /** Boosts leave headroom: a larger gain clips loud scenes, and a limiter is not available everywhere. */
        const val MAX_BAND_DB = 6f
    }
}

data class AudioEnhancerProfile(
    val bassDb: Float,
    val midDb: Float,
    val trebleDb: Float,
    val compressorThresholdDb: Float,
    val compressorRatio: Float,
    val attackMs: Float = 8f,
    val releaseMs: Float = 160f,
)

object AudioEnhancerProfiles {
    /** The most a band may be boosted when no limiter protects the output (before Android 9). */
    const val MAX_BOOST_WITHOUT_LIMITER_DB = 4f

    fun hasBoost(profile: AudioEnhancerProfile): Boolean =
        profile.bassDb > 0f || profile.midDb > 0f || profile.trebleDb > 0f

    /** [profile] with every boost brought down to what is safe without a limiter; cuts are left alone. */
    fun withoutLimiter(profile: AudioEnhancerProfile): AudioEnhancerProfile = profile.copy(
        bassDb = profile.bassDb.coerceAtMost(MAX_BOOST_WITHOUT_LIMITER_DB),
        midDb = profile.midDb.coerceAtMost(MAX_BOOST_WITHOUT_LIMITER_DB),
        trebleDb = profile.trebleDb.coerceAtMost(MAX_BOOST_WITHOUT_LIMITER_DB),
    )

    fun profile(mode: AudioEnhancerMode, custom: AudioEnhancerSettings): AudioEnhancerProfile = when (mode) {
        AudioEnhancerMode.OFF -> AudioEnhancerProfile(0f, 0f, 0f, 0f, 1f)
        AudioEnhancerMode.CINEMA -> AudioEnhancerProfile(3f, 1f, 2f, -24f, 3f, attackMs = 8f, releaseMs = 180f)
        AudioEnhancerMode.MUSIC -> AudioEnhancerProfile(2f, -1f, 3f, -18f, 2f, attackMs = 10f, releaseMs = 160f)
        AudioEnhancerMode.DIALOGUE -> AudioEnhancerProfile(-2f, 4f, 2f, -30f, 4f, attackMs = 5f, releaseMs = 120f)
        AudioEnhancerMode.CUSTOM -> custom.bounded().let {
            AudioEnhancerProfile(
                it.bassDb,
                it.midDb,
                it.trebleDb,
                it.compressorThresholdDb,
                it.compressorRatio,
            )
        }
    }
}
