package com.darkflix.tv.playback

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerPreferencesTest {
    @Test
    fun `ad blocking is on by default`() {
        assertTrue(PlayerSettings().adBlockEnabled)
        assertTrue(PlayerPreferences(MapPreferences()).settings.value.adBlockEnabled)
    }

    @Test
    fun `the ad blocking choice is persisted and read back`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(store)

        preferences.update { it.copy(adBlockEnabled = false) }

        assertFalse(preferences.settings.value.adBlockEnabled)
        assertEquals(false, store.values["ad_block_enabled"])
        assertFalse(PlayerPreferences(store).settings.value.adBlockEnabled)

        preferences.update { it.copy(adBlockEnabled = true) }
        assertTrue(PlayerPreferences(store).settings.value.adBlockEnabled)
    }

    @Test
    fun `existing keys and defaults are unchanged`() {
        val store = MapPreferences()
        val preferences = PlayerPreferences(store)
        assertEquals("fr", preferences.settings.value.preferredAudioLanguage)
        assertEquals("fr", preferences.settings.value.preferredSubtitleLanguage)
        assertTrue(preferences.settings.value.subtitlesEnabled)
        assertNull(preferences.settings.value.maxVideoHeight)
        assertTrue(preferences.settings.value.autoplayNextEpisode)

        preferences.update { it.copy(maxVideoHeight = 720, autoplayNextEpisode = false, adBlockEnabled = false) }
        val reread = PlayerPreferences(store).settings.value
        assertEquals(720, reread.maxVideoHeight)
        assertFalse(reread.autoplayNextEpisode)
        assertFalse(reread.adBlockEnabled)
        assertEquals(setOf("audio_language", "subtitle_language", "subtitles_enabled", "max_video_height", "autoplay_next", "ad_block_enabled", "video_fit", "seek_step_seconds", "volume_boost_db"), store.values.keys)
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
