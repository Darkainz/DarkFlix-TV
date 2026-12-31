package com.darkflix.tv.download

import com.darkflix.tv.core.SettingsFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadLanguagePreferenceTest {
    private class MemorySettings : SettingsFile {
        private val values = mutableMapOf<String, Any>()

        override fun getString(key: String, default: String?): String? = values[key] as? String ?: default
        override fun getBoolean(key: String, default: Boolean): Boolean = values[key] as? Boolean ?: default
        override fun getInt(key: String, default: Int): Int = values[key] as? Int ?: default
        override fun getFloat(key: String, default: Float): Float = values[key] as? Float ?: default
        override fun keys(): Set<String> = values.keys

        override fun edit(changes: SettingsFile.Editor.() -> Unit) {
            val editor = object : SettingsFile.Editor {
                override fun putString(key: String, value: String) { values[key] = value }
                override fun putBoolean(key: String, value: Boolean) { values[key] = value }
                override fun putInt(key: String, value: Int) { values[key] = value }
                override fun putFloat(key: String, value: Float) { values[key] = value }
                override fun remove(key: String) { values.remove(key) }
                override fun clear() = values.clear()
            }
            editor.changes()
        }
    }

    @Test
    fun `language preference stays empty until the user picks one and remembers the last pick`() {
        val file = MemorySettings()
        val preference = DownloadLanguagePreference(file)
        assertNull(preference.language)

        preference.remember("   ")
        assertNull(preference.language)

        preference.remember("VOSTFR")
        assertEquals("VOSTFR", preference.language)
        assertEquals("VOSTFR", DownloadLanguagePreference(file).language)

        preference.remember("VF")
        assertEquals("VF", preference.language)
        assertEquals("VF", DownloadLanguagePreference(file).language)
    }

    @Test
    fun `preference without storage still works in memory`() {
        val preference = DownloadLanguagePreference()
        assertNull(preference.language)
        preference.remember("VF")
        assertEquals("VF", preference.language)
    }
}
