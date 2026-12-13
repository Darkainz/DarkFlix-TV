package com.darkflix.tv.provider

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * User choices about providers: which ones are enabled and the values of their config fields
 * (server URL, API key...). Values live in a private [SharedPreferences] file excluded from backups.
 *
 * [changes] emits a new version number after every write, so the [ProviderManager] and the screens
 * can react without polling.
 */
interface ProviderSettingsStore {
    val changes: StateFlow<Int>
    fun isEnabled(info: ProviderInfo): Boolean
    fun setEnabled(providerId: String, enabled: Boolean)
    fun configValue(providerId: String, key: String): String?
    fun setConfigValue(providerId: String, key: String, value: String?)
}

class SharedPreferencesProviderSettings(context: Context) : ProviderSettingsStore {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
    private val version = MutableStateFlow(0)
    override val changes: StateFlow<Int> = version.asStateFlow()

    override fun isEnabled(info: ProviderInfo): Boolean =
        prefs.getBoolean(enabledKey(info.id), info.enabledByDefault)

    override fun setEnabled(providerId: String, enabled: Boolean) {
        prefs.edit().putBoolean(enabledKey(providerId), enabled).apply()
        version.value++
    }

    override fun configValue(providerId: String, key: String): String? =
        prefs.getString(configKey(providerId, key), null)?.takeIf { it.isNotBlank() }

    override fun setConfigValue(providerId: String, key: String, value: String?) {
        prefs.edit().apply {
            if (value.isNullOrBlank()) {
                remove(configKey(providerId, key))
            } else {
                putString(configKey(providerId, key), value.trim())
            }
        }.apply()
        version.value++
    }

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
