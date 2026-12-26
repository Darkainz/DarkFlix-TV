package com.darkflix.tv.playback

import android.content.SharedPreferences
import com.darkflix.tv.core.SharedPreferencesFile
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceMemoryTest {
    private var now = 1_000_000L
    private val prefs = SourceMemoryPreferences()
    private val memory = StoredSourceMemory(SharedPreferencesFile(prefs)) { now }
    private val vidsrc = source("a", "one", label = "VidSrc")

    @Test
    fun `an unknown source scores zero`() {
        assertEquals(0, memory.score(vidsrc))
    }

    @Test
    fun `a failure stops counting after a day, a success does not`() {
        memory.recordFailure(vidsrc)
        assertEquals(-1, memory.score(vidsrc))

        now += SourceMemory.FAILURE_TTL_MS
        assertEquals(0, memory.score(vidsrc))

        memory.recordSuccess(vidsrc)
        now += 10 * SourceMemory.FAILURE_TTL_MS
        assertEquals(1, memory.score(vidsrc))
    }

    @Test
    fun `the latest outcome wins and scores stay bounded`() {
        repeat(5) { memory.recordFailure(vidsrc) }
        assertEquals(-SourceMemory.MAX_SCORE, memory.score(vidsrc))

        memory.recordSuccess(vidsrc)
        assertEquals(1, memory.score(vidsrc))

        repeat(5) { memory.recordSuccess(vidsrc) }
        assertEquals(SourceMemory.MAX_SCORE, memory.score(vidsrc))

        memory.recordFailure(vidsrc)
        assertEquals(-1, memory.score(vidsrc))
    }

    @Test
    fun `the picture a source really gave is kept through later outcomes`() {
        assertEquals(0, memory.height(vidsrc))
        memory.recordSuccess(vidsrc)
        memory.recordHeight(vidsrc, 360)
        assertEquals(360, memory.height(vidsrc))
        assertEquals(1, memory.score(vidsrc))

        memory.recordSuccess(vidsrc)
        memory.recordFailure(vidsrc)
        assertEquals(360, memory.height(vidsrc))
        assertEquals(-1, memory.score(vidsrc))

        memory.recordHeight(vidsrc, 0)
        assertEquals(360, memory.height(vidsrc))
    }

    @Test
    fun `entries written before heights were kept still read`() {
        prefs.edit().putString(SourceMemory.familyOf(vidsrc), "2:$now").apply()
        assertEquals(2, memory.score(vidsrc))
        assertEquals(0, memory.height(vidsrc))
    }

    @Test
    fun `a full memory is emptied only for a new kind of source`() {
        val sources = (1..StoredSourceMemory.MAX_ENTRIES).map { source("a", "one", label = "Server $it") }
        sources.forEach(memory::recordSuccess)

        memory.recordSuccess(sources.first())
        assertEquals(1, memory.score(sources.last()))

        memory.recordSuccess(vidsrc)
        assertEquals(1, memory.score(vidsrc))
        assertEquals(0, memory.score(sources.last()))
    }

    @Test
    fun `sources of one provider and label share their memory`() {
        memory.recordSuccess(vidsrc)

        assertEquals(1, memory.score(source("a", "another-title", label = "VidSrc")))
        assertEquals(0, memory.score(source("b", "one", label = "VidSrc")))
    }
}

/** The little of [SharedPreferences] the source memory uses. */
private class SourceMemoryPreferences : SharedPreferences {
    private val values = mutableMapOf<String, String>()

    override fun getAll(): MutableMap<String, *> = values
    override fun getString(key: String, defValue: String?): String? = values[key] ?: defValue
    override fun contains(key: String): Boolean = key in values
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String, defValue: Int): Int = defValue
    override fun getLong(key: String, defValue: Long): Long = defValue
    override fun getFloat(key: String, defValue: Float): Float = defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = defValue
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = mutableMapOf<String, String?>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = this
        override fun putInt(key: String, value: Int) = this
        override fun putLong(key: String, value: Long) = this
        override fun putFloat(key: String, value: Float) = this
        override fun putBoolean(key: String, value: Boolean) = this
        override fun remove(key: String) = apply { pending[key] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clear) values.clear()
            pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
        }
    }
}
