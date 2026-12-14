package com.darkflix.tv.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderStatus
import com.darkflix.tv.ui.components.attempt
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** One configurable field of a provider, with its display value (secrets masked). */
data class ConfigFieldUi(
    val field: ProviderConfigField,
    val displayValue: String,
    /** Current value for non-secret fields (pre-fills the dialog); always null for secrets. */
    val editableValue: String?,
    val isSet: Boolean,
)

/** A provider row of the "Sources" section. */
data class ProviderSettingsUi(
    val id: String,
    val name: String,
    val description: String,
    val enabled: Boolean,
    val fields: List<ConfigFieldUi>,
    val statusLine: String,
)

/** A choice in a "Lecture" setting (label shown, value stored). */
data class Choice<T>(val label: String, val value: T)

data class SettingsUiState(
    val providers: List<ProviderSettingsUi> = emptyList(),
    val player: PlayerSettings = PlayerSettings(),
    /** Short confirmation shown after a "Données" action ("Cache vidé."). */
    val message: String? = null,
    val versionName: String = "",
)

/**
 * Réglages: provider toggles and config fields, playback preferences, data clean-up.
 * The player preferences are passed as a flow plus an update function, so this class stays testable
 * without an Android context.
 */
class SettingsViewModel(
    private val providerManager: ProviderManager,
    private val library: LibraryRepository,
    providerChanges: Flow<Int>,
    playerSettings: StateFlow<PlayerSettings>,
    private val updatePlayer: ((PlayerSettings) -> PlayerSettings) -> Unit,
    private val versionName: String,
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        providerChanges.map { providerManager.statuses().map(::toUi) },
        playerSettings,
        message,
    ) { providers, player, note ->
        SettingsUiState(providers, player, note, versionName)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        SettingsUiState(providerManager.statuses().map(::toUi), playerSettings.value, null, versionName),
    )

    fun setProviderEnabled(id: String, enabled: Boolean) = providerManager.setEnabled(id, enabled)

    /** Stores a config value; null or blank removes it. */
    fun setConfigValue(providerId: String, key: String, value: String?) =
        providerManager.setConfigValue(providerId, key, value?.trim()?.takeIf { it.isNotEmpty() })

    fun updatePlayerSettings(transform: (PlayerSettings) -> PlayerSettings) = updatePlayer(transform)

    fun clearCache() = launchWithMessage("Cache vidé.") { providerManager.clearCache() }

    fun clearHistory() = launchWithMessage("Historique effacé.") {
        library.clearHistory()
        library.clearRecentlyViewed()
    }

    fun clearSearchHistory() = launchWithMessage("Recherches récentes effacées.") { library.clearSearchHistory() }

    fun dismissMessage() {
        message.value = null
    }

    private fun launchWithMessage(success: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            message.value = if (attempt { action() }.isSuccess) success else "L’opération a échoué. Réessayez."
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L

        val LANGUAGE_CHOICES: List<Choice<String?>> = listOf(
            Choice("Par défaut", null),
            Choice("Français", "fr"),
            Choice("Anglais", "en"),
            Choice("Japonais", "ja"),
        )

        val QUALITY_CHOICES: List<Choice<Int?>> = listOf(
            Choice("Auto", null),
            Choice("1080p", 1080),
            Choice("720p", 720),
            Choice("480p", 480),
        )

        /** Next value of a cycling setting (OK on the row moves to the next choice). */
        fun <T> next(choices: List<Choice<T>>, current: T): T {
            val index = choices.indexOfFirst { it.value == current }
            return choices[(index + 1).mod(choices.size)].value
        }

        fun <T> labelOf(choices: List<Choice<T>>, current: T): String =
            choices.firstOrNull { it.value == current }?.label ?: current?.toString() ?: choices.first().label

        /** Maps a provider status to its row, never exposing secret values. */
        fun toUi(status: ProviderStatus): ProviderSettingsUi {
            val fields = status.info.configFields.map { field ->
                val value = status.configValues[field.key]?.takeIf { it.isNotBlank() }
                ConfigFieldUi(
                    field = field,
                    displayValue = com.darkflix.tv.ui.components.MediaFormat.configDisplay(value, field.secret),
                    editableValue = if (field.secret) null else value,
                    isSet = value != null,
                )
            }
            return ProviderSettingsUi(
                id = status.info.id,
                name = status.info.displayName,
                description = status.info.description,
                enabled = status.enabled,
                fields = fields,
                statusLine = statusLine(status.enabled, fields),
            )
        }

        private fun statusLine(enabled: Boolean, fields: List<ConfigFieldUi>): String {
            if (!enabled) return "Désactivée"
            val missing = fields.filterNot { it.isSet }.map { it.field.label }
            return if (missing.isEmpty()) "Activée" else "Activée · non renseigné : ${missing.joinToString(", ")}"
        }
    }
}
