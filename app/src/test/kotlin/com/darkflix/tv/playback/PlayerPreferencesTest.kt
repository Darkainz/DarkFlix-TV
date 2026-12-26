package com.darkflix.tv.playback

import android.content.SharedPreferences
import com.darkflix.tv.core.SharedPreferencesFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPreferencesTest {
    @Test
    fun `ad blocking is on by default`() {
        assertTrue(PlayerSettings().adBlockEnabled)
        assertTrue(PlayerPreferences(SharedPreferencesFile(MapPreferences())).settings.value.adBlockEnabled)
        assertEquals(VideoEnhancement.OFF, PlayerPreferences(SharedPreferencesFile(MapPreferences())).settings.value.videoEnhancement)
    }

    @Test
    fun `video enhancement is persisted and invalid stored modes default to off`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))

        preferences.update { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }

        assertEquals("STANDARD", store.values["video_enhancement"])
        assertEquals(VideoEnhancement.STANDARD, PlayerPreferences(SharedPreferencesFile(store)).settings.value.videoEnhancement)

        store.values["video_enhancement"] = "ANIME"
        assertEquals(VideoEnhancement.OFF, PlayerPreferences(SharedPreferencesFile(store)).settings.value.videoEnhancement)
    }

    @Test
    fun `the ad blocking choice is persisted and read back`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))

        preferences.update { it.copy(adBlockEnabled = false) }

        assertFalse(preferences.settings.value.adBlockEnabled)
        assertEquals(false, store.values["ad_block_enabled"])
        assertFalse(PlayerPreferences(SharedPreferencesFile(store)).settings.value.adBlockEnabled)

        preferences.update { it.copy(adBlockEnabled = true) }
        assertTrue(PlayerPreferences(SharedPreferencesFile(store)).settings.value.adBlockEnabled)
    }

    @Test
    fun `existing keys and defaults are unchanged`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))
        assertEquals("fr", preferences.settings.value.preferredAudioLanguage)
        assertEquals("fr", preferences.settings.value.preferredSubtitleLanguage)
        assertTrue(preferences.settings.value.subtitlesEnabled)
        assertNull(preferences.settings.value.maxVideoHeight)
        assertTrue(preferences.settings.value.autoplayNextEpisode)

        preferences.update {
            it.copy(
                maxVideoHeight = 720,
                autoplayNextEpisode = false,
                adBlockEnabled = false,
            )
        }
        val reread = PlayerPreferences(SharedPreferencesFile(store)).settings.value
        assertEquals(720, reread.maxVideoHeight)
        assertFalse(reread.autoplayNextEpisode)
        assertFalse(reread.adBlockEnabled)
        assertEquals(
            setOf(
                "audio_language", "subtitle_language", "subtitles_enabled", "max_video_height",
                "autoplay_next", "ad_block_enabled", "video_fit", "seek_step_seconds",
                "volume_boost_db", "video_enhancement", "audio_enhancer_mode",
                "audio_enhancer_bass_db", "audio_enhancer_mid_db", "audio_enhancer_treble_db",
                "audio_enhancer_threshold_db", "audio_enhancer_ratio", "video_picture_mode",
                "video_picture_contrast", "video_picture_saturation", "video_picture_brightness",
                "video_picture_sepia",
            ),
            store.values.keys,
        )
    }

    @Test
    fun `a language left to the stream default is removed from the file`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))
        preferences.update { it.copy(preferredAudioLanguage = "ja") }
        assertEquals("ja", store.values["audio_language"])

        preferences.update { it.copy(preferredAudioLanguage = null) }

        assertNull(store.values["audio_language"])
        assertNull(preferences.settings.value.preferredAudioLanguage)
    }

    @Test
    fun `explicit off choice is persisted for a future player session`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))
        preferences.update { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }
        preferences.update { it.copy(videoEnhancement = VideoEnhancement.OFF) }

        assertEquals("OFF", store.values["video_enhancement"])
        assertEquals(VideoEnhancement.OFF, PlayerPreferences(SharedPreferencesFile(store)).settings.value.videoEnhancement)
    }

    @Test
    fun `auto mode is persisted and a detected failure stays suppressed until mode changes`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))
        preferences.update { it.copy(videoEnhancement = VideoEnhancement.AUTO) }
        preferences.suppressAutomaticEnhancement()

        assertTrue(preferences.automaticEnhancementSuppressed)
        val reopened = PlayerPreferences(SharedPreferencesFile(store))
        assertEquals(VideoEnhancement.AUTO, reopened.settings.value.videoEnhancement)
        assertTrue(reopened.automaticEnhancementSuppressed)

        reopened.update { it.copy(videoEnhancement = VideoEnhancement.STANDARD) }
        assertFalse(reopened.automaticEnhancementSuppressed)
        reopened.update { it.copy(videoEnhancement = VideoEnhancement.AUTO) }
        assertFalse(reopened.automaticEnhancementSuppressed)
    }

    @Test
    fun `automatic failure suppression never overrides an explicit off choice`() {
        val preferences = PlayerPreferences(SharedPreferencesFile(MapPreferences()))

        preferences.suppressAutomaticEnhancement()

        assertEquals(VideoEnhancement.OFF, preferences.settings.value.videoEnhancement)
        assertFalse(preferences.automaticEnhancementSuppressed)
    }

    @Test
    fun `audio and picture profiles and bounded custom values persist`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(SharedPreferencesFile(store))

        preferences.update {
            it.copy(
                audioEnhancerMode = AudioEnhancerMode.CUSTOM,
                customAudioEnhancer = AudioEnhancerSettings(
                    bassDb = 12f,
                    midDb = -3f,
                    trebleDb = 2f,
                    compressorThresholdDb = -45f,
                    compressorRatio = 9f,
                ),
                videoPictureMode = VideoPictureMode.CUSTOM,
                customVideoPicture = VideoPictureAdjustment(
                    contrast = 1.8f,
                    saturation = -1f,
                    brightness = 0.6f,
                    sepia = 0.7f,
                ),
            )
        }

        val reread = PlayerPreferences(SharedPreferencesFile(store)).settings.value
        assertEquals(AudioEnhancerMode.CUSTOM, reread.audioEnhancerMode)
        assertEquals(AudioEnhancerSettings(6f, -3f, 2f, -40f, 8f), reread.customAudioEnhancer)
        assertEquals(VideoPictureMode.CUSTOM, reread.videoPictureMode)
        assertEquals(VideoPictureAdjustment(1.5f, 0f, 0.7f, 0.5f), reread.customVideoPicture)
    }

}

/** Minimal in-memory [SharedPreferences] for [PlayerPreferences]. */
private class MapPreferences : SharedPreferences {
    val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = values
    override fun getString(key: String, defValue: String?): String? = if (key in values) values[key] as? String else defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, Any?>()
        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { pending[key] = null }
        override fun clear() = apply { values.clear() }
        override fun commit(): Boolean {
            values.putAll(pending)
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
