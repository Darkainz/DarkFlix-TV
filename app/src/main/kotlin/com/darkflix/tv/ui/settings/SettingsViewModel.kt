package com.darkflix.tv.ui.settings

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.core.AppLanguage
import com.darkflix.tv.R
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
    /** Interface and metadata language chosen in the "Langue" tab. */
    val language: AppLanguage = AppLanguage.DEFAULT,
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
    /** The app language and how to change it (the screen then restarts the app). */
    private val language: StateFlow<AppLanguage> = MutableStateFlow(AppLanguage.DEFAULT),
    private val storeLanguage: (AppLanguage) -> Unit = {},
) : ViewModel() {

    private val message = MutableStateFlow<String?>(null)
    private val sourcesMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SettingsUiState> = combine(
        providerChanges.map { providerManager.statuses().map(::toUi) },
        playerSettings,
        message,
        sourcesMessage,
        language,
    ) { providers, player, note, sourcesNote, appLanguage ->
        SettingsUiState(providers, player, note, versionName, sourcesNote, appLanguage)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        SettingsUiState(providerManager.statuses().map(::toUi), playerSettings.value, null, versionName, language = language.value),
    )

    /**
     * Stores [choice] as the app language. Returns true when it changed: the screen must then restart
     * the app so every text, row and synopsis is loaded again in that language.
     */
    fun setLanguage(choice: AppLanguage): Boolean {
        if (choice == language.value) return false
        storeLanguage(choice)
        return true
    }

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

    fun clearCache() = launchWithMessage(AppStrings.get(R.string.settings_cache_cleared)) { providerManager.clearCache() }

    fun clearHistory() = launchWithMessage(AppStrings.get(R.string.settings_history_cleared)) {
        library.clearHistory()
        library.clearRecentlyViewed()
    }

    fun clearSearchHistory() = launchWithMessage(AppStrings.get(R.string.settings_searches_cleared)) {
        library.clearSearchHistory()
    }

    fun dismissMessage() {
        message.value = null
    }

    private fun launchWithMessage(success: String, action: suspend () -> Unit) {
        viewModelScope.launch {
            message.value = if (attempt { action() }.isSuccess) success else AppStrings.get(R.string.settings_action_failed)
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MILLIS = 5_000L
        val TOKEN_SAVED_MESSAGE: String get() = AppStrings.get(R.string.settings_token_saved)
        val TOKEN_REMOVED_MESSAGE: String get() = AppStrings.get(R.string.settings_token_removed)
        val STORE_ERROR_MESSAGE: String get() = AppStrings.get(R.string.settings_store_error)
        val TMDB_TOKEN_SET: String get() = AppStrings.get(R.string.settings_token_set)
        val TMDB_TOKEN_HINT: String get() = AppStrings.get(R.string.settings_token_hint)

        val AD_BLOCK_TITLE: String get() = AppStrings.get(R.string.settings_ad_block)
        val AD_BLOCK_HINT: String get() = AppStrings.get(R.string.settings_ad_block_hint)

        /** The "Langue" tab, in order: each language named in itself, then the device language. */
        val APP_LANGUAGES: List<AppLanguage> = listOf(AppLanguage.FRENCH, AppLanguage.ENGLISH, AppLanguage.SYSTEM)

        /** Flips the web player ad blocking, leaving every other player setting untouched. */
        fun toggleAdBlock(settings: PlayerSettings): PlayerSettings = settings.copy(adBlockEnabled = !settings.adBlockEnabled)

        val LANGUAGE_CHOICES: List<Choice<String?>> get() = listOf(
            Choice(AppStrings.get(R.string.choice_default), null),
            Choice(AppStrings.get(R.string.lang_french), "fr"),
            Choice(AppStrings.get(R.string.lang_english), "en"),
            Choice(AppStrings.get(R.string.lang_spanish), "es"),
            Choice(AppStrings.get(R.string.lang_german), "de"),
            Choice(AppStrings.get(R.string.lang_italian), "it"),
            Choice(AppStrings.get(R.string.lang_portuguese), "pt"),
            Choice(AppStrings.get(R.string.lang_japanese), "ja"),
        )

        val QUALITY_CHOICES: List<Choice<Int?>> get() = listOf(
            Choice(AppStrings.get(R.string.quality_auto), null),
            Choice("1080p", 1080),
            Choice("720p", 720),
            Choice("480p", 480),
        )

        val VIDEO_ENHANCEMENT_CHOICES get() = listOf(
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
            val fields = status.info.configFields.map { declared ->
                val field = declared.localized()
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
                description = status.info.descriptionRes.takeIf { it != 0 }?.let { AppStrings.get(it) }
                    ?: status.info.description,
                enabled = status.enabled,
                fields = fields,
                statusLine = statusLine(status.enabled, fields),
            )
        }

        private fun statusLine(enabled: Boolean, fields: List<ConfigFieldUi>): String {
            if (!enabled) return AppStrings.get(R.string.provider_disabled)
            val missing = fields.filterNot { it.isSet }.map { it.field.label }
            return if (missing.isEmpty()) {
                AppStrings.get(R.string.provider_enabled)
            } else {
                AppStrings.get(R.string.provider_enabled_missing, missing.joinToString(", "))
            }
        }

        /** Label and hint in the app language when the source gives resources for them. */
        private fun ProviderConfigField.localized(): ProviderConfigField = copy(
            label = labelRes.takeIf { it != 0 }?.let { AppStrings.get(it) } ?: label,
            hint = hintRes.takeIf { it != 0 }?.let { AppStrings.get(it) } ?: hint,
        )
    }
}
