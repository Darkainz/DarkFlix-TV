package com.darkflix.tv.playback

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.SettingsFile
import com.darkflix.tv.core.TextKey
import com.darkflix.tv.core.Texts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How the picture fills the screen: whole frame, cropped to fill, or stretched. */
enum class VideoFit(private val labelKey: TextKey, val css: String) {
    FIT(Texts.video_fit_fit, "contain"),
    ZOOM(Texts.video_fit_zoom, "cover"),
    STRETCH(Texts.video_fit_stretch, "fill"),
    ;

    val label: String get() = AppStrings.get(labelKey)
}

/** Skip lengths offered for the rewind and forward controls. */
val SEEK_STEPS_SECONDS = listOf(5, 10, 30)

/** Extra gain offered by the native player, in decibels. */
val VOLUME_BOOSTS_DB = listOf(0, 6, 10)

/** GPU video processing choices; STANDARD is mild experimental sharpening, not super-resolution. */
enum class VideoEnhancement(private val labelKey: TextKey) {
    OFF(Texts.video_enhancement_off),
    STANDARD(Texts.video_enhancement_standard),
    AUTO(Texts.video_enhancement_auto),
    ;

    val label: String get() = AppStrings.get(labelKey)
}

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
    val videoEnhancement: VideoEnhancement = VideoEnhancement.OFF,
    val audioEnhancerMode: AudioEnhancerMode = AudioEnhancerMode.OFF,
    val customAudioEnhancer: AudioEnhancerSettings = AudioEnhancerSettings(),
    val videoPictureMode: VideoPictureMode = VideoPictureMode.OFF,
    val customVideoPicture: VideoPictureAdjustment = VideoPictureAdjustment(),
)

class PlayerPreferences(private val file: SettingsFile) {
    private val state = MutableStateFlow(read())
    val settings: StateFlow<PlayerSettings> = state.asStateFlow()
    val automaticEnhancementSuppressed: Boolean
        get() = file.getBoolean(KEY_AUTO_ENHANCEMENT_SUPPRESSED, false)

    fun update(transform: (PlayerSettings) -> PlayerSettings) {
        val proposed = transform(state.value)
        val next = proposed.copy(
            customAudioEnhancer = proposed.customAudioEnhancer.bounded(),
            customVideoPicture = proposed.customVideoPicture.bounded(),
        )
        val enhancementChanged = next.videoEnhancement != state.value.videoEnhancement
        file.edit {
            // A language left to the stream default is not stored.
            fun putOrRemove(key: String, value: String?) = if (value == null) remove(key) else putString(key, value)
            putOrRemove(KEY_AUDIO, next.preferredAudioLanguage)
            putOrRemove(KEY_SUBTITLE, next.preferredSubtitleLanguage)
            putBoolean(KEY_SUBTITLES_ENABLED, next.subtitlesEnabled)
            putInt(KEY_MAX_HEIGHT, next.maxVideoHeight ?: 0)
            putBoolean(KEY_AUTOPLAY, next.autoplayNextEpisode)
            putBoolean(KEY_AD_BLOCK, next.adBlockEnabled)
            putString(KEY_FIT, next.videoFit.name)
            putInt(KEY_SEEK_STEP, next.seekStepSeconds)
            putInt(KEY_BOOST, next.volumeBoostDb)
            putString(KEY_VIDEO_ENHANCEMENT, next.videoEnhancement.name)
            putString(KEY_AUDIO_ENHANCER, next.audioEnhancerMode.name)
            putFloat(KEY_AUDIO_BASS, next.customAudioEnhancer.bassDb)
            putFloat(KEY_AUDIO_MID, next.customAudioEnhancer.midDb)
            putFloat(KEY_AUDIO_TREBLE, next.customAudioEnhancer.trebleDb)
            putFloat(KEY_AUDIO_THRESHOLD, next.customAudioEnhancer.compressorThresholdDb)
            putFloat(KEY_AUDIO_RATIO, next.customAudioEnhancer.compressorRatio)
            putString(KEY_VIDEO_PICTURE, next.videoPictureMode.name)
            putFloat(KEY_PICTURE_CONTRAST, next.customVideoPicture.contrast)
            putFloat(KEY_PICTURE_SATURATION, next.customVideoPicture.saturation)
            putFloat(KEY_PICTURE_BRIGHTNESS, next.customVideoPicture.brightness)
            putFloat(KEY_PICTURE_SEPIA, next.customVideoPicture.sepia)
            if (enhancementChanged) putBoolean(KEY_AUTO_ENHANCEMENT_SUPPRESSED, false)
        }
        state.value = next
    }

    /** Prevents AUTO from retrying a failed effect until the user explicitly changes modes. */
    fun suppressAutomaticEnhancement() {
        if (state.value.videoEnhancement == VideoEnhancement.AUTO) {
            file.edit { putBoolean(KEY_AUTO_ENHANCEMENT_SUPPRESSED, true) }
        }
    }

    private fun read(): PlayerSettings {
        val defaults = PlayerSettings()
        return PlayerSettings(
            preferredAudioLanguage = file.getString(KEY_AUDIO, defaults.preferredAudioLanguage),
            preferredSubtitleLanguage = file.getString(KEY_SUBTITLE, defaults.preferredSubtitleLanguage),
            subtitlesEnabled = file.getBoolean(KEY_SUBTITLES_ENABLED, defaults.subtitlesEnabled),
            maxVideoHeight = file.getInt(KEY_MAX_HEIGHT, 0).takeIf { it > 0 },
            autoplayNextEpisode = file.getBoolean(KEY_AUTOPLAY, defaults.autoplayNextEpisode),
            adBlockEnabled = file.getBoolean(KEY_AD_BLOCK, defaults.adBlockEnabled),
            videoFit = VideoFit.entries.firstOrNull { it.name == file.getString(KEY_FIT, null) } ?: defaults.videoFit,
            seekStepSeconds = file.getInt(KEY_SEEK_STEP, defaults.seekStepSeconds)
                .takeIf { it in SEEK_STEPS_SECONDS } ?: defaults.seekStepSeconds,
            volumeBoostDb = file.getInt(KEY_BOOST, 0).takeIf { it in VOLUME_BOOSTS_DB } ?: 0,
            videoEnhancement = VideoEnhancement.entries.firstOrNull {
                it.name == file.getString(KEY_VIDEO_ENHANCEMENT, null)
            } ?: defaults.videoEnhancement,
            audioEnhancerMode = AudioEnhancerMode.entries.firstOrNull {
                it.name == file.getString(KEY_AUDIO_ENHANCER, null)
            } ?: defaults.audioEnhancerMode,
            customAudioEnhancer = AudioEnhancerSettings(
                bassDb = file.getFloat(KEY_AUDIO_BASS, 0f),
                midDb = file.getFloat(KEY_AUDIO_MID, 0f),
                trebleDb = file.getFloat(KEY_AUDIO_TREBLE, 0f),
                compressorThresholdDb = file.getFloat(KEY_AUDIO_THRESHOLD, -20f),
                compressorRatio = file.getFloat(KEY_AUDIO_RATIO, 1f),
            ).bounded(),
            videoPictureMode = VideoPictureMode.entries.firstOrNull {
                it.name == file.getString(KEY_VIDEO_PICTURE, null)
            } ?: defaults.videoPictureMode,
            customVideoPicture = VideoPictureAdjustment(
                contrast = file.getFloat(KEY_PICTURE_CONTRAST, 1f),
                saturation = file.getFloat(KEY_PICTURE_SATURATION, 1f),
                brightness = file.getFloat(KEY_PICTURE_BRIGHTNESS, 1f),
                sepia = file.getFloat(KEY_PICTURE_SEPIA, 0f),
            ).bounded(),
        )
    }

    companion object {
        /** Name of the saved file on every platform. */
        const val FILE_NAME = "darkflix_player"

        private const val KEY_AUDIO = "audio_language"
        private const val KEY_SUBTITLE = "subtitle_language"
        private const val KEY_SUBTITLES_ENABLED = "subtitles_enabled"
        private const val KEY_MAX_HEIGHT = "max_video_height"
        private const val KEY_AUTOPLAY = "autoplay_next"
        private const val KEY_AD_BLOCK = "ad_block_enabled"
        private const val KEY_FIT = "video_fit"
        private const val KEY_SEEK_STEP = "seek_step_seconds"
        private const val KEY_BOOST = "volume_boost_db"
        private const val KEY_VIDEO_ENHANCEMENT = "video_enhancement"
        private const val KEY_AUTO_ENHANCEMENT_SUPPRESSED = "video_enhancement_auto_suppressed"
        private const val KEY_AUDIO_ENHANCER = "audio_enhancer_mode"
        private const val KEY_AUDIO_BASS = "audio_enhancer_bass_db"
        private const val KEY_AUDIO_MID = "audio_enhancer_mid_db"
        private const val KEY_AUDIO_TREBLE = "audio_enhancer_treble_db"
        private const val KEY_AUDIO_THRESHOLD = "audio_enhancer_threshold_db"
        private const val KEY_AUDIO_RATIO = "audio_enhancer_ratio"
        private const val KEY_VIDEO_PICTURE = "video_picture_mode"
        private const val KEY_PICTURE_CONTRAST = "video_picture_contrast"
        private const val KEY_PICTURE_SATURATION = "video_picture_saturation"
        private const val KEY_PICTURE_BRIGHTNESS = "video_picture_brightness"
        private const val KEY_PICTURE_SEPIA = "video_picture_sepia"
    }
}
