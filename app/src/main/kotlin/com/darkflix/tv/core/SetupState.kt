package com.darkflix.tv.core

/** Whether the one-time first-launch set-up (TMDB token) has been dealt with, by saving a token or skipping. */
interface SetupState {
    val isTmdbSetupCompleted: Boolean
    fun markTmdbSetupCompleted()
}

/** [SetupState] kept in the small settings file [FILE_NAME]. */
class StoredSetupState(private val file: SettingsFile) : SetupState {

    override val isTmdbSetupCompleted: Boolean
        get() = file.getBoolean(TMDB_SETUP_COMPLETED_KEY, false)

    override fun markTmdbSetupCompleted() {
        file.edit { putBoolean(TMDB_SETUP_COMPLETED_KEY, true) }
    }

    companion object {
        const val FILE_NAME = "darkflix_setup"
        private const val TMDB_SETUP_COMPLETED_KEY = "tmdb_setup_completed"
    }
}
