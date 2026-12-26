package com.darkflix.tv.core

import android.content.Context
import android.content.SharedPreferences

/** [SettingsFile] kept in a private [SharedPreferences] file. */
class SharedPreferencesFile(private val prefs: SharedPreferences) : SettingsFile {
    constructor(context: Context, name: String) : this(
        context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE),
    )

    override fun getString(key: String, default: String?): String? = prefs.getString(key, default)

    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    override fun edit(changes: SettingsFile.Editor.() -> Unit) {
        val editor = prefs.edit()
        object : SettingsFile.Editor {
            override fun putString(key: String, value: String) {
                editor.putString(key, value)
            }

            override fun putBoolean(key: String, value: Boolean) {
                editor.putBoolean(key, value)
            }

            override fun remove(key: String) {
                editor.remove(key)
            }
        }.changes()
        editor.apply()
    }
}
