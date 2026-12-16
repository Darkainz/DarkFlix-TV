package com.darkflix.tv.playback

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the picture fills the screen: whole frame, cropped to fill, or stretched. */
enum class VideoFit(val label: String, val css: String) {
    FIT("Ajustée", "contain"),
    ZOOM("Remplie", "cover"),
    STRETCH("Étirée", "fill"),
}

/** Skip lengths offered for the rewind and forward controls. */
val SEEK_STEPS_SECONDS = listOf(5, 10, 30)

/** Extra gain offered by the native player, in decibels. */
val VOLUME_BOOSTS_DB = listOf(0, 6, 10)

/** Playback choices remembered between sessions. */
data class PlayerSettings(
    /** ISO 639-1 code ("fr", "ja", "en"), or null for the stream default. */
    val preferredAudioLanguage: String? = "fr",
    /** ISO 639-1 code used when subtitles are enabled. */
    val preferredSubtitleLanguage: String? = "fr",
    val subtitlesEnabled: Boolean = true,
    /** Maximum video height, or null for automatic quality. */
    val maxVideoHeight: Int? = null,
    val autoplayNextEpisode: Boolean = true,
    /** Blocks known ad and tracker hosts in the embedded web player (see [AdBlocker]). */
    val adBlockEnabled: Boolean = true,
    val videoFit: VideoFit = VideoFit.FIT,
    val seekStepSeconds: Int = 10,
    val volumeBoostDb: Int = 0,
)

class PlayerPreferences internal constructor(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences("darkflix_player", Context.MODE_PRIVATE),
    )

    private val state = MutableStateFlow(read())
    val settings: StateFlow<PlayerSettings> = state.asStateFlow()

    fun update(transform: (PlayerSettings) -> PlayerSettings) {
        val next = transform(state.value)
        prefs.edit()
            .putString(KEY_AUDIO, next.preferredAudioLanguage)
            .putString(KEY_SUBTITLE, next.preferredSubtitleLanguage)
            .putBoolean(KEY_SUBTITLES_ENABLED, next.subtitlesEnabled)
            .putInt(KEY_MAX_HEIGHT, next.maxVideoHeight ?: 0)
            .putBoolean(KEY_AUTOPLAY, next.autoplayNextEpisode)
            .putBoolean(KEY_AD_BLOCK, next.adBlockEnabled)
            .putString(KEY_FIT, next.videoFit.name)
            .putInt(KEY_SEEK_STEP, next.seekStepSeconds)
            .putInt(KEY_BOOST, next.volumeBoostDb)
            .apply()
        state.value = next
    }

    private fun read(): PlayerSettings {
        val defaults = PlayerSettings()
        return PlayerSettings(
            preferredAudioLanguage = prefs.getString(KEY_AUDIO, defaults.preferredAudioLanguage),
            preferredSubtitleLanguage = prefs.getString(KEY_SUBTITLE, defaults.preferredSubtitleLanguage),
            subtitlesEnabled = prefs.getBoolean(KEY_SUBTITLES_ENABLED, defaults.subtitlesEnabled),
            maxVideoHeight = prefs.getInt(KEY_MAX_HEIGHT, 0).takeIf { it > 0 },
            autoplayNextEpisode = prefs.getBoolean(KEY_AUTOPLAY, defaults.autoplayNextEpisode),
            adBlockEnabled = prefs.getBoolean(KEY_AD_BLOCK, defaults.adBlockEnabled),
            videoFit = VideoFit.entries.firstOrNull { it.name == prefs.getString(KEY_FIT, null) } ?: defaults.videoFit,
            seekStepSeconds = prefs.getInt(KEY_SEEK_STEP, defaults.seekStepSeconds)
                .takeIf { it in SEEK_STEPS_SECONDS } ?: defaults.seekStepSeconds,
            volumeBoostDb = prefs.getInt(KEY_BOOST, 0).takeIf { it in VOLUME_BOOSTS_DB } ?: 0,
        )
    }

    private companion object {
        const val KEY_AUDIO = "audio_language"
        const val KEY_SUBTITLE = "subtitle_language"
        const val KEY_SUBTITLES_ENABLED = "subtitles_enabled"
        const val KEY_MAX_HEIGHT = "max_video_height"
        const val KEY_AUTOPLAY = "autoplay_next"
        const val KEY_AD_BLOCK = "ad_block_enabled"
        const val KEY_FIT = "video_fit"
        const val KEY_SEEK_STEP = "seek_step_seconds"
        const val KEY_BOOST = "volume_boost_db"
    }
}
