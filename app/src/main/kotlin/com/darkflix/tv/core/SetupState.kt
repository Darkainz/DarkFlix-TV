package com.darkflix.tv.core

import android.content.Context

/** Whether the one-time first-launch set-up (TMDB token) has been dealt with, by saving a token or skipping. */
interface SetupState {
    val isTmdbSetupCompleted: Boolean
    fun markTmdbSetupCompleted()
}

/** [SetupState] kept in the small private preferences file `darkflix_setup`. */
class SharedPreferencesSetupState(context: Context) : SetupState {
    private val prefs = context.applicationContext.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    override val isTmdbSetupCompleted: Boolean
        get() = prefs.getBoolean(TMDB_SETUP_COMPLETED_KEY, false)

    override fun markTmdbSetupCompleted() {
        prefs.edit().putBoolean(TMDB_SETUP_COMPLETED_KEY, true).apply()
    }

    companion object {
        const val FILE_NAME = "darkflix_setup"
        private const val TMDB_SETUP_COMPLETED_KEY = "tmdb_setup_completed"
    }
}
