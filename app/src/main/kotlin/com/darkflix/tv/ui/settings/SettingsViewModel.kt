package com.darkflix.tv.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.playback.PlayerSettings
import com.darkflix.tv.playback.VideoEnhancement
import com.darkflix.tv.provider.ProviderConfigField
import com.darkflix.tv.provider.ProviderManager
import com.darkflix.tv.provider.ProviderStatus
import com.darkflix.tv.ui.components.attempt
import com.darkflix.tv.ui.setup.TmdbToken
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
    /** Short confirmation or error after editing a source setting ("Jeton supprimé de cet appareil."). */
    val sourcesMessage: String? = null,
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
    /** Called when the TMDB token is saved or removed here: the first-launch screen must not come back. */
    private val markSetupCompleted: () -> Unit = {},
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)
    private val sourcesMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        providerChanges.map { providerManager.statuses().map(::toUi) },
        playerSettings,
        message,
        sourcesMessage,
    ) { providers, player, note, sourcesNote ->
        SettingsUiState(providers, player, note, versionName, sourcesNote)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        SettingsUiState(providerManager.statuses().map(::toUi), playerSettings.value, null, versionName),
    )

    fun setProviderEnabled(id: String, enabled: Boolean) = providerManager.setEnabled(id, enabled)

    /**
     * Stores a config value; null or blank removes it. A secret that cannot be stored encrypted is not
     * stored at all and an error message is shown instead.
     */
    fun setConfigValue(providerId: String, key: String, value: String?) {
        val clean = value?.trim()?.takeIf { it.isNotEmpty() }
        val isTmdbToken = providerId == TmdbToken.PROVIDER_ID && key == TmdbToken.KEY
        sourcesMessage.value = try {
            providerManager.setConfigValue(providerId, key, if (isTmdbToken) clean?.let(TmdbToken::normalize) else clean)
            if (isTmdbToken) markSetupCompleted()
            when {
                !isTmdbToken -> null
                clean == null -> TOKEN_REMOVED_MESSAGE
                else -> TOKEN_SAVED_MESSAGE
            }
        } catch (_: Exception) {
            STORE_ERROR_MESSAGE
        }
    }

    /** Removes the saved TMDB token from this device. */
    fun removeTmdbToken() = setConfigValue(TmdbToken.PROVIDER_ID, TmdbToken.KEY, null)

    fun dismissSourcesMessage() {
        sourcesMessage.value = null
    }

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
        const val TOKEN_SAVED_MESSAGE = "Jeton enregistré de manière chiffrée sur cet appareil."
        const val TOKEN_REMOVED_MESSAGE = "Jeton supprimé de cet appareil."
        const val STORE_ERROR_MESSAGE = "Impossible d’enregistrer cette valeur de façon sécurisée."
        const val TMDB_TOKEN_SET = "Jeton enregistré (chiffré)"
        const val TMDB_TOKEN_HINT = "Jeton d’accès en lecture (v4) de themoviedb.org, dans Paramètres › API. " +
            "Il reste chiffré sur cet appareil et n’est jamais affiché."

        const val AD_BLOCK_TITLE = "Bloquer les publicités du lecteur web"
        const val AD_BLOCK_HINT = "Bloque les régies publicitaires et traceurs connus dans les lecteurs web intégrés."

        /** Flips the web player ad blocking, leaving every other player setting untouched. */
        fun toggleAdBlock(settings: PlayerSettings): PlayerSettings = settings.copy(adBlockEnabled = !settings.adBlockEnabled)

        val LANGUAGE_CHOICES: List<Choice<String?>> = listOf(
            Choice("Par défaut", null),
            Choice("Français", "fr"),
            Choice("Anglais", "en"),
            Choice("Espagnol", "es"),
            Choice("Allemand", "de"),
            Choice("Italien", "it"),
            Choice("Portugais", "pt"),
            Choice("Japonais", "ja"),
        )

        val QUALITY_CHOICES: List<Choice<Int?>> = listOf(
            Choice("Auto", null),
            Choice("1080p", 1080),
            Choice("720p", 720),
            Choice("480p", 480),
        )

        val VIDEO_ENHANCEMENT_CHOICES = listOf(
            Choice(VideoEnhancement.OFF.label, VideoEnhancement.OFF),
            Choice(VideoEnhancement.STANDARD.label, VideoEnhancement.STANDARD),
            Choice(VideoEnhancement.AUTO.label, VideoEnhancement.AUTO),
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
                val tmdbToken = status.info.id == TmdbToken.PROVIDER_ID && field.key == TmdbToken.KEY
                ConfigFieldUi(
                    field = if (tmdbToken) field.copy(hint = TMDB_TOKEN_HINT) else field,
                    displayValue = when {
                        tmdbToken && value != null -> TMDB_TOKEN_SET
                        else -> com.darkflix.tv.ui.components.MediaFormat.configDisplay(value, field.secret)
                    },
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
