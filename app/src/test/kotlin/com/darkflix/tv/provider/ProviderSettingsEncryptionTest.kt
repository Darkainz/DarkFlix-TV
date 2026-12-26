package com.darkflix.tv.provider

import android.content.SharedPreferences
import com.darkflix.tv.core.KeySecretBox
import com.darkflix.tv.core.SecretBox
import com.darkflix.tv.core.SharedPreferencesFile
import com.darkflix.tv.domain.model.MediaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.spec.SecretKeySpec

class ProviderSettingsEncryptionTest {
    private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
    private val prefs = FakePreferences()
    private val fields = ProviderSecretFields().apply {
        register(
            listOf(
                info("tmdb", ProviderConfigField("readAccessToken", "Jeton", secret = true)),
                info("jellyfin", ProviderConfigField("url", "Adresse"), ProviderConfigField("apiKey", "Clé", secret = true)),
            ),
        )
    }
    private var box: SecretBox = KeySecretBox { key }

    private fun store() = StoredProviderSettings(SharedPreferencesFile(prefs), box, fields)

    private fun info(id: String, vararg config: ProviderConfigField) = ProviderInfo(
        id = id,
        displayName = id,
        capabilities = emptySet(),
        supportedTypes = MediaType.entries.toSet(),
        configFields = config.toList(),
    )

    @Test
    fun `a secret is stored encrypted and read back in clear`() {
        val settings = store()

        settings.setConfigValue("tmdb", "readAccessToken", "  tok-123  ")

        val stored = prefs.raw("provider.tmdb.config.readAccessToken")!!
        assertTrue(stored.startsWith("enc:v1:"))
        assertFalse(stored.contains("tok-123"))
        assertEquals("tok-123", settings.configValue("tmdb", "readAccessToken"))
        assertEquals("tok-123", store().configValue("tmdb", "readAccessToken"))
    }

    @Test
    fun `non secret fields are stored as they are`() {
        val settings = store()

        settings.setConfigValue("jellyfin", "url", " http://192.168.1.10:8096 ")

        assertEquals("http://192.168.1.10:8096", prefs.raw("provider.jellyfin.config.url"))
        assertEquals("http://192.168.1.10:8096", settings.configValue("jellyfin", "url"))
    }

    @Test
    fun `a legacy plaintext secret is still read and re encrypted`() {
        prefs.putRaw("provider.jellyfin.config.apiKey", "legacy-key")
        val settings = store()

        assertEquals("legacy-key", settings.configValue("jellyfin", "apiKey"))

        val stored = prefs.raw("provider.jellyfin.config.apiKey")!!
        assertTrue(stored.startsWith("enc:v1:"))
        assertEquals("legacy-key", store().configValue("jellyfin", "apiKey"))
    }

    @Test
    fun `a legacy plaintext secret is kept when encryption is not possible`() {
        prefs.putRaw("provider.jellyfin.config.apiKey", "legacy-key")
        box = FailingBox(sealFails = true)

        assertEquals("legacy-key", store().configValue("jellyfin", "apiKey"))
        assertEquals("legacy-key", prefs.raw("provider.jellyfin.config.apiKey"))
    }

    @Test
    fun `a value that cannot be decrypted is treated as unset and removed`() {
        val settings = store()
        settings.setConfigValue("tmdb", "readAccessToken", "tok")
        box = KeySecretBox { SecretKeySpec(ByteArray(32) { 99 }, "AES") } // key lost: another key now

        val reopened = store()
        assertNull(reopened.configValue("tmdb", "readAccessToken"))
        assertNull(prefs.raw("provider.tmdb.config.readAccessToken"))
        assertTrue(reopened.changes.value > 0)
    }

    @Test
    fun `a tampered or malformed sealed value is treated as unset`() {
        val sealed = KeySecretBox { key }.seal("tok")
        prefs.putRaw("provider.tmdb.config.readAccessToken", sealed.dropLast(1) + if (sealed.last() == '0') "1" else "0")
        assertNull(store().configValue("tmdb", "readAccessToken"))
        assertNull(prefs.raw("provider.tmdb.config.readAccessToken"))

        prefs.putRaw("provider.tmdb.config.readAccessToken", "enc:v1:not-hex")
        assertNull(store().configValue("tmdb", "readAccessToken"))
        assertNull(prefs.raw("provider.tmdb.config.readAccessToken"))
    }

    @Test
    fun `a broken keystore never crashes a read`() {
        prefs.putRaw("provider.tmdb.config.readAccessToken", "enc:v1:00:00")
        box = FailingBox(openFails = true)

        assertNull(store().configValue("tmdb", "readAccessToken"))
    }

    @Test
    fun `saving a secret without a usable key fails and never stores plaintext`() {
        box = FailingBox(sealFails = true)
        val settings = store()

        assertThrows(SecretStorageException::class.java) {
            settings.setConfigValue("tmdb", "readAccessToken", "tok")
        }
        assertNull(prefs.raw("provider.tmdb.config.readAccessToken"))
        assertNull(settings.configValue("tmdb", "readAccessToken"))
    }

    @Test
    fun `blank or null removes the value and every write bumps the version`() {
        val settings = store()
        settings.setConfigValue("tmdb", "readAccessToken", "tok")
        val afterSet = settings.changes.value

        settings.setConfigValue("tmdb", "readAccessToken", "   ")

        assertNull(settings.configValue("tmdb", "readAccessToken"))
        assertNull(prefs.raw("provider.tmdb.config.readAccessToken"))
        assertEquals(afterSet + 1, settings.changes.value)
    }

    @Test
    fun `a replaced secret is read as the new value`() {
        val settings = store()
        settings.setConfigValue("tmdb", "readAccessToken", "first")
        settings.setConfigValue("tmdb", "readAccessToken", "second")

        assertEquals("second", settings.configValue("tmdb", "readAccessToken"))
    }

    @Test
    fun `enabled flags are unaffected`() {
        val settings = store()
        val tmdb = info("tmdb")

        assertTrue(settings.isEnabled(tmdb))
        settings.setEnabled("tmdb", false)
        assertFalse(store().isEnabled(tmdb))
    }

    @Test
    fun `secret lookup knows only the registered secret fields`() {
        assertTrue(fields.isSecret("tmdb", "readAccessToken"))
        assertTrue(fields.isSecret("jellyfin", "apiKey"))
        assertFalse(fields.isSecret("jellyfin", "url"))
        assertFalse(ProviderSecretFields().isSecret("tmdb", "readAccessToken"))
    }

    @Test
    fun `in memory settings keep working for existing tests`() {
        val settings = InMemoryProviderSettings()
        settings.setConfigValue("tmdb", "readAccessToken", "tok")
        assertEquals("tok", settings.configValue("tmdb", "readAccessToken"))
    }

    private class FailingBox(private val sealFails: Boolean = false, private val openFails: Boolean = false) : SecretBox {
        override fun seal(plain: String): String =
            if (sealFails) throw java.security.KeyStoreException("no keystore") else "enc:v1:$plain"

        override fun open(sealed: String): String =
            if (openFails) throw java.security.ProviderException("keystore down") else sealed.removePrefix("enc:v1:")
    }
}

/** Minimal in-memory [SharedPreferences] (the Android one is not available in JVM tests). */
internal class FakePreferences : SharedPreferences {
    private val values = linkedMapOf<String, Any?>()

    fun raw(key: String): String? = values[key] as? String
    fun putRaw(key: String, value: String) {
        values[key] = value
    }

    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String, defValue: String?): String? = values[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = defValues
    override fun getInt(key: String, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = key in values
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val pending = linkedMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()
        private var clear = false

        override fun putString(key: String, value: String?) = apply { pending[key] = value }
        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { pending[key] = values }
        override fun putInt(key: String, value: Int) = apply { pending[key] = value }
        override fun putLong(key: String, value: Long) = apply { pending[key] = value }
        override fun putFloat(key: String, value: Float) = apply { pending[key] = value }
        override fun putBoolean(key: String, value: Boolean) = apply { pending[key] = value }
        override fun remove(key: String) = apply { removed += key; pending.remove(key) }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            apply()
            return true
        }

        override fun apply() {
            if (clear) values.clear()
            removed.forEach { values.remove(it) }
            values.putAll(pending)
        }
    }
}
