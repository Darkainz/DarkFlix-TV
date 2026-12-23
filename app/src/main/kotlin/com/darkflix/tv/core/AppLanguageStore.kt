package com.darkflix.tv.core

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.core.os.ConfigurationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * The app language: stored choice, Android's per-app language and the localized resources.
 *
 * - API 33+: the choice is handed to Android's per-app language ([LocaleManager]), which recreates the
 *   activities, keeps it across restarts and lists the app in the system's "App languages" settings
 *   (from the generated `locales_config`). A change made there is picked up on the next start.
 * - API 23-32: the choice lives in the app preferences only and [wrap] applies it to each activity's
 *   context, as AppCompat does on those versions.
 */
class AppLanguageStore(context: Context) : StringLookup {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private val state: MutableStateFlow<AppLanguage>

    init {
        val reconciled = LanguageRules.reconcile(
            stored = AppLanguage.fromStored(prefs.getString(KEY, null)),
            systemAppTags = if (Build.VERSION.SDK_INT >= 33) systemAppTags() else null,
        )
        prefs.edit().putString(KEY, AppLanguage.stored(reconciled.language)).apply()
        if (reconciled.applyToSystem && Build.VERSION.SDK_INT >= 33) applyToSystem(reconciled.language)
        state = MutableStateFlow(reconciled.language)
    }

    /** The choice made in Settings. */
    val language: StateFlow<AppLanguage> = state.asStateFlow()

    /** Metadata language, read by the providers on every request. */
    fun content(): ContentLanguage = LanguageRules.content(state.value, deviceTags())

    /** Stores [language] and applies it; the caller restarts the screens ([restart]). */
    fun set(language: AppLanguage) {
        if (language == state.value) return
        prefs.edit().putString(KEY, AppLanguage.stored(language)).apply()
        state.value = language
        cachedResources = null
        if (Build.VERSION.SDK_INT >= 33) applyToSystem(language)
    }

    @Volatile
    private var cachedResources: Pair<AppLanguage, Resources>? = null

    /** Resources in the language shown on screen, whatever the API level. */
    private fun resources(): Resources {
        val effective = LanguageRules.effective(state.value, deviceTags())
        cachedResources?.let { (language, resources) -> if (language == effective) return resources }
        val configuration = Configuration(appContext.resources.configuration)
        configuration.setLocale(Locale.forLanguageTag(effective.tag ?: AppLanguage.DEFAULT.tag!!))
        return appContext.createConfigurationContext(configuration).resources.also {
            cachedResources = effective to it
        }
    }

    override fun get(id: Int, args: Array<out Any>): String =
        if (args.isEmpty()) resources().getString(id) else resources().getString(id, *args)

    override fun plural(id: Int, count: Int, args: Array<out Any>): String =
        resources().getQuantityString(id, count, *args)

    override fun locale(): Locale =
        Locale.forLanguageTag(LanguageRules.effective(state.value, deviceTags()).tag ?: AppLanguage.DEFAULT.tag!!)

    @RequiresApi(33)
    private fun systemAppTags(): List<String> {
        val locales = appContext.getSystemService(LocaleManager::class.java)?.applicationLocales ?: return emptyList()
        return (0 until locales.size()).map { locales[it].toLanguageTag() }
    }

    @RequiresApi(33)
    private fun applyToSystem(language: AppLanguage) {
        val locales = language.tag?.let(LocaleList::forLanguageTags) ?: LocaleList.getEmptyLocaleList()
        appContext.getSystemService(LocaleManager::class.java)?.applicationLocales = locales
    }

    companion object {
        private const val PREFS = "app_language"
        private const val KEY = "language"

        /** The device languages, preferred first, unaffected by the app's own choice. */
        fun deviceTags(): List<String> {
            val locales = ConfigurationCompat.getLocales(Resources.getSystem().configuration)
            return (0 until locales.size()).mapNotNull { locales[it]?.toLanguageTag() }
        }

        /**
         * For `attachBaseContext` of every activity: a context whose resources are in the chosen language.
         * Below API 33 this is how the choice is applied. On API 33+ Android applies it, but only
         * asynchronously: the first activity of the very first launch still starts in the device language,
         * so the context is corrected while it does not match yet. Unchanged when the app follows the device.
         */
        fun wrap(base: Context): Context {
            val stored = AppLanguage.fromStored(
                base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null),
            ) ?: AppLanguage.DEFAULT
            val tag = stored.tag ?: return base
            val current = ConfigurationCompat.getLocales(base.resources.configuration)[0]
            if (Build.VERSION.SDK_INT >= 33 && primaryTag(current?.toLanguageTag()) == tag) return base
            val locale = Locale.forLanguageTag(tag)
            val configuration = Configuration(base.resources.configuration)
            configuration.setLocale(locale)
            return base.createConfigurationContext(configuration)
        }

        /**
         * Starts the app over on its first screen after a language change: every screen and its state
         * is rebuilt, so nothing already loaded stays in the previous language.
         */
        fun restart(activity: Activity) {
            val intent = activity.packageManager.getLaunchIntentForPackage(activity.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                ?: return activity.recreate()
            activity.startActivity(intent)
            activity.finish()
        }
    }
}
