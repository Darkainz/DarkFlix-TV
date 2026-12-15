package com.darkflix.tv.playback

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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
        )
    }

    private companion object {
        const val KEY_AUDIO = "audio_language"
        const val KEY_SUBTITLE = "subtitle_language"
        const val KEY_SUBTITLES_ENABLED = "subtitles_enabled"
        const val KEY_MAX_HEIGHT = "max_video_height"
        const val KEY_AUTOPLAY = "autoplay_next"
        const val KEY_AD_BLOCK = "ad_block_enabled"
    }
}
