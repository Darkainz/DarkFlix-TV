package com.darkflix.tv.ui.setup

import com.darkflix.tv.core.AppStrings
import com.darkflix.tv.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.darkflix.tv.core.SetupState
import com.darkflix.tv.provider.ProviderSettingsStore
import com.darkflix.tv.providers.tmdb.TmdbMapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the TMDB read access token lives in the provider settings. */
object TmdbToken {
    const val PROVIDER_ID = TmdbMapper.PROVIDER_ID
    const val KEY = "readAccessToken"

    fun isConfigured(settings: ProviderSettingsStore): Boolean = settings.configValue(PROVIDER_ID, KEY) != null

    /** What a user typically pastes: surrounding blanks and a "Bearer " prefix are not part of the token. */
    fun normalize(input: String): String = input.trim().removePrefix("Bearer ").removePrefix("bearer ").trim()
}

/**
 * The first-launch screen is shown once, before Home, when TMDB has no token and the user has not
 * yet saved one or chosen to continue without.
 */
fun needsTmdbSetup(settings: ProviderSettingsStore, setupState: SetupState): Boolean =
    !setupState.isTmdbSetupCompleted && !TmdbToken.isConfigured(settings)

/** How the set-up screen ended. */
enum class SetupOutcome { TOKEN_SAVED, SKIPPED }

/** A short message under the field; [isError] picks its colour. */
data class SetupMessage(val text: String, val isError: Boolean)

/** State of the first-launch TMDB screen. The saved token is never part of it, only what is being typed. */
data class TmdbSetupUiState(
    val token: String = "",
    val busy: Boolean = false,
    val message: SetupMessage? = null,
    /** Set once the set-up is settled; the screen then leaves for Home. */
    val outcome: SetupOutcome? = null,
) {
    val canSave: Boolean get() = TmdbToken.normalize(token).isNotEmpty() && !busy
}

/**
 * First-launch TMDB token screen: saves the token (encrypted by the settings store) or skips, and
 * marks the set-up completed in both cases so the screen never comes back.
 * Storing touches the Keystore, so it runs on [ioDispatcher].
 */
class TmdbSetupViewModel(
    private val settings: ProviderSettingsStore,
    private val setupState: SetupState,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val state = MutableStateFlow(TmdbSetupUiState())
    val uiState: StateFlow<TmdbSetupUiState> = state.asStateFlow()

    fun onTokenChange(text: String) {
        state.update { it.copy(token = text, message = null) }
    }

    fun save() {
        val current = state.value
        val token = TmdbToken.normalize(current.token)
        if (token.isEmpty() || current.busy || current.outcome != null) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val failure = runStoring(SAVE_ERROR) {
                settings.setConfigValue(TmdbToken.PROVIDER_ID, TmdbToken.KEY, token)
                setupState.markTmdbSetupCompleted()
            }
            state.update {
                if (failure == null) {
                    TmdbSetupUiState(message = SetupMessage(SAVED_MESSAGE, isError = false), outcome = SetupOutcome.TOKEN_SAVED)
                } else {
                    it.copy(busy = false, message = failure)
                }
            }
        }
    }

    fun skip() {
        val current = state.value
        if (current.busy || current.outcome != null) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            val failure = runStoring(SKIP_ERROR) { setupState.markTmdbSetupCompleted() }
            state.update {
                if (failure == null) TmdbSetupUiState(outcome = SetupOutcome.SKIPPED) else it.copy(busy = false, message = failure)
            }
        }
    }

    /** Runs [block] off the main thread; returns the error message to show, or null on success. */
    private suspend fun runStoring(errorText: String, block: () -> Unit): SetupMessage? = try {
        withContext(ioDispatcher) { block() }
        null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // SecretStorageException (Keystore unavailable) or any storage failure: nothing was stored in clear.
        SetupMessage(errorText, isError = true)
    }

    companion object {
        val SAVED_MESSAGE: String get() = AppStrings.get(R.string.settings_token_saved)
        val SAVE_ERROR: String get() = AppStrings.get(R.string.setup_save_error)
        val SKIP_ERROR: String get() = AppStrings.get(R.string.setup_skip_error)
    }
}
