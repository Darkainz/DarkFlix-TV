package com.darkflix.tv.playback

/** Native audio effects are best-effort: their availability depends on the Android TV audio engine. */
enum class AudioEnhancerMode(val label: String) {
    OFF("Désactivé"),
    CINEMA("Cinéma"),
    MUSIC("Musique"),
    DIALOGUE("Dialogue clair"),
    CUSTOM("Personnalisé"),
}

data class AudioEnhancerSettings(
    val bassDb: Float = 0f,
    val midDb: Float = 0f,
    val trebleDb: Float = 0f,
    val compressorThresholdDb: Float = -20f,
    val compressorRatio: Float = 1f,
) {
    fun bounded(): AudioEnhancerSettings = copy(
        bassDb = bassDb.coerceIn(-10f, 10f),
        midDb = midDb.coerceIn(-10f, 10f),
        trebleDb = trebleDb.coerceIn(-10f, 10f),
        compressorThresholdDb = compressorThresholdDb.coerceIn(-40f, 0f),
        compressorRatio = compressorRatio.coerceIn(1f, 8f),
    )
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
