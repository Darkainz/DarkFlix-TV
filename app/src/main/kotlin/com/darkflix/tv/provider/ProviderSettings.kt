package com.darkflix.tv.provider

import android.content.Context
import android.content.SharedPreferences
import com.darkflix.tv.core.KeystoreSecretBox
import com.darkflix.tv.core.SecretBox
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/**
 * User choices about providers: which ones are enabled and the values of their config fields
 * (server URL, API key...). Values live in a private [SharedPreferences] file excluded from backups.
 * Fields declared `secret` in [ProviderInfo.configFields] are stored encrypted.
 *
 * [changes] emits a new version number after every write, so the [ProviderManager] and the screens
 * can react without polling.
 */
interface ProviderSettingsStore {
    val changes: StateFlow<Int>
    fun isEnabled(info: ProviderInfo): Boolean
    fun setEnabled(providerId: String, enabled: Boolean)
    fun configValue(providerId: String, key: String): String?

    /**
     * Stores [value] (null or blank removes it).
     * @throws SecretStorageException when a secret field cannot be stored encrypted; it is never stored in clear.
     */
    fun setConfigValue(providerId: String, key: String, value: String?)
}

/** A secret could not be encrypted (Keystore unavailable or broken), so it was not stored. */
class SecretStorageException(cause: Throwable) : IllegalStateException("Secret cannot be stored securely", cause)

/** Tells the settings store which config fields hold secrets. */
fun interface SecretFields {
    fun isSecret(providerId: String, key: String): Boolean
}

/**
 * [SecretFields] filled once the providers exist.
 * AppContainer builds the settings before the providers (they read their config through the settings),
 * so the store gets this lookup first and [register] is called as soon as the providers are created.
 * Until then no field is considered secret; nothing reads or writes settings in that window.
 */
class ProviderSecretFields : SecretFields {
    @Volatile
    private var secrets: Set<Pair<String, String>> = emptySet()

    fun register(infos: Iterable<ProviderInfo>) {
        secrets = infos.flatMap { info ->
            info.configFields.filter { it.secret }.map { info.id to it.key }
        }.toSet()
    }

    override fun isSecret(providerId: String, key: String): Boolean = (providerId to key) in secrets
}

/**
 * [ProviderSettingsStore] backed by [SharedPreferences].
 *
 * Secret fields are sealed with [secretBox] (`enc:v1:<iv>:<ciphertext>`) and opened transparently by
 * [configValue]. A legacy plaintext value of a secret field is still read, and re-encrypted at once.
 * A sealed value that cannot be opened (key lost, backup restored on another device, corruption) is
 * treated as unset and removed: it never crashes the app.
 */
class SharedPreferencesProviderSettings(
    private val prefs: SharedPreferences,
    private val secretBox: SecretBox,
    private val secretFields: SecretFields,
) : ProviderSettingsStore {

    constructor(
        context: Context,
        secretFields: SecretFields,
        secretBox: SecretBox = KeystoreSecretBox(),
    ) : this(context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE), secretBox, secretFields)

    private val version = MutableStateFlow(0)
    override val changes: StateFlow<Int> = version.asStateFlow()

    /** Decrypted values by preference key, so the Keystore is not queried on every provider call. */
    private val opened = ConcurrentHashMap<String, Opened>()
    private val lock = Any()

    override fun isEnabled(info: ProviderInfo): Boolean =
        prefs.getBoolean(enabledKey(info.id), info.enabledByDefault)

    override fun setEnabled(providerId: String, enabled: Boolean) {
        prefs.edit().putBoolean(enabledKey(providerId), enabled).apply()
        version.update { it + 1 }
    }

    override fun configValue(providerId: String, key: String): String? {
        val prefKey = configKey(providerId, key)
        val stored = prefs.getString(prefKey, null)?.takeIf { it.isNotBlank() } ?: return null
        return when {
            SecretBox.isSealed(stored) -> synchronized(lock) { openStored(prefKey, stored) }
            secretFields.isSecret(providerId, key) -> synchronized(lock) { migrateLegacy(prefKey, stored) }
            else -> stored
        }
    }

    override fun setConfigValue(providerId: String, key: String, value: String?) {
        val prefKey = configKey(providerId, key)
        val clean = value?.trim()?.takeIf { it.isNotEmpty() }
        synchronized(lock) {
            opened.remove(prefKey)
            when {
                clean == null -> prefs.edit().remove(prefKey).apply()
                secretFields.isSecret(providerId, key) -> {
                    val sealed = try {
                        secretBox.seal(clean)
                    } catch (e: Exception) {
                        throw SecretStorageException(e)
                    }
                    prefs.edit().putString(prefKey, sealed).apply()
                    opened[prefKey] = Opened(sealed, clean)
                }
                else -> prefs.edit().putString(prefKey, clean).apply()
            }
        }
        version.update { it + 1 }
    }

    private fun openStored(prefKey: String, stored: String): String? {
        opened[prefKey]?.takeIf { it.sealed == stored }?.let { return it.plain }
        val plain = try {
            secretBox.open(stored).takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
        if (plain == null) {
            prefs.edit().remove(prefKey).apply()
            opened.remove(prefKey)
            version.update { it + 1 }
            return null
        }
        opened[prefKey] = Opened(stored, plain)
        return plain
    }

    /** Encrypts a plaintext secret found in the file; if that fails the value is kept and used as is. */
    private fun migrateLegacy(prefKey: String, plain: String): String {
        val sealed = try {
            secretBox.seal(plain)
        } catch (_: Exception) {
            return plain
        }
        prefs.edit().putString(prefKey, sealed).apply()
        opened[prefKey] = Opened(sealed, plain)
        return plain
    }

    private class Opened(val sealed: String, val plain: String)

    private fun enabledKey(providerId: String) = "provider.$providerId.enabled"
    private fun configKey(providerId: String, key: String) = "provider.$providerId.config.$key"

    companion object {
        const val FILE_NAME = "darkflix_providers"
    }
}

/** In-memory store for unit tests. */
class InMemoryProviderSettings(
    private val enabled: MutableMap<String, Boolean> = mutableMapOf(),
    private val config: MutableMap<String, String> = mutableMapOf(),
) : ProviderSettingsStore {
    private val version = MutableStateFlow(0)
    override val changes: StateFlow<Int> = version.asStateFlow()

    override fun isEnabled(info: ProviderInfo): Boolean = enabled[info.id] ?: info.enabledByDefault

    override fun setEnabled(providerId: String, enabled: Boolean) {
        this.enabled[providerId] = enabled
        version.value++
    }

    override fun configValue(providerId: String, key: String): String? = config["$providerId.$key"]

    override fun setConfigValue(providerId: String, key: String, value: String?) {
        if (value.isNullOrBlank()) config.remove("$providerId.$key") else config["$providerId.$key"] = value
        version.value++
    }
}
