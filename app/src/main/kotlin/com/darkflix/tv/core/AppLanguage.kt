package com.darkflix.tv.core

/**
 * The language chosen in Settings. It drives both the interface (Android resources) and the metadata
 * (titles, synopses, episode names asked of TMDB and the other sources).
 *
 * French is the default: the app was French-only before this setting existed, and its users are
 * French-speaking. [SYSTEM] follows the device, falling back to French when the device language is
 * not one the app is translated into.
 */
enum class AppLanguage(
    /** BCP-47 tag stored in the preferences and given to Android; null for [SYSTEM]. */
    val tag: String?,
) {
    SYSTEM(null),
    FRENCH("fr"),
    ENGLISH("en"),
    ;

    companion object {
        val DEFAULT = FRENCH

        /** The stored value back to a language; null when nothing (or something unknown) was stored. */
        fun fromStored(value: String?): AppLanguage? = when (value) {
            null -> null
            STORED_SYSTEM -> SYSTEM
            else -> fromTag(value)
        }

        /** The supported language of a BCP-47 tag ("fr-CA" is French); null for other languages. */
        fun fromTag(tag: String?): AppLanguage? {
            val primary = primaryTag(tag) ?: return null
            return entries.firstOrNull { it.tag == primary }
        }

        /** What is written in the preferences for [language]. */
        fun stored(language: AppLanguage): String = language.tag ?: STORED_SYSTEM

        private const val STORED_SYSTEM = "system"
    }
}

/**
 * The language metadata is asked in, as the sources need it.
 *
 * [code] is the primary subtag ("fr", "en") used to tag synopses, to rank them and in cache keys.
 * [tmdbLanguage] and [region] are TMDB's `language` and `region` parameters. [fallbackTmdbLanguages]
 * are tried, in order, when a text is missing in [tmdbLanguage] (TMDB returns an empty overview rather
 * than one in another language).
 */
data class ContentLanguage(
    val code: String,
    val tmdbLanguage: String,
    val region: String,
    val fallbackTmdbLanguages: List<String>,
) {
    /** Every TMDB language worth asking, preferred first. */
    val tmdbLanguages: List<String> get() = listOf(tmdbLanguage) + fallbackTmdbLanguages

    /** Part of the cache keys of anything whose text depends on the language. */
    val cacheTag: String get() = "$code-$region"

    companion object {
        const val ENGLISH_TMDB = "en-US"

        val FRENCH = ContentLanguage("fr", "fr-FR", "FR", listOf(ENGLISH_TMDB))
        val ENGLISH = ContentLanguage("en", ENGLISH_TMDB, "US", emptyList())
    }
}

/** Pure rules linking the stored choice, Android's per-app language and the content language. */
object LanguageRules {
    /**
     * The language to use and whether it must be handed to Android's per-app language (API 33+).
     *
     * [stored] is the app's own preference (null before any choice). [systemAppTags] is what Android
     * holds as the per-app language: null below API 33 (there is no such thing), an empty list when it
     * is not set (the app follows the device). On API 33+ Android is the source of truth, because the
     * user can also change the app language in the system settings:
     * - a language set there wins;
     * - nothing set there and nothing stored yet: first launch, French is applied;
     * - nothing set there but French or English stored: the user reset it in the system settings, so the
     *   app now follows the device.
     */
    fun reconcile(stored: AppLanguage?, systemAppTags: List<String>?): Reconciled {
        if (systemAppTags == null) return Reconciled(stored ?: AppLanguage.DEFAULT, applyToSystem = false)
        val fromSystem = systemAppTags.firstNotNullOfOrNull(AppLanguage::fromTag)
        return when {
            fromSystem != null -> Reconciled(fromSystem, applyToSystem = false)
            systemAppTags.isNotEmpty() -> Reconciled(AppLanguage.SYSTEM, applyToSystem = false)
            stored == null -> Reconciled(AppLanguage.DEFAULT, applyToSystem = true)
            else -> Reconciled(AppLanguage.SYSTEM, applyToSystem = false)
        }
    }

    data class Reconciled(val language: AppLanguage, val applyToSystem: Boolean)

    /**
     * The interface language actually shown for [setting]: the device's first supported language for
     * [AppLanguage.SYSTEM] (as Android picks resources), French when it has none.
     */
    fun effective(setting: AppLanguage, deviceTags: List<String>): AppLanguage = when (setting) {
        AppLanguage.SYSTEM -> deviceTags.firstNotNullOfOrNull(AppLanguage::fromTag) ?: AppLanguage.DEFAULT
        else -> setting
    }

    /**
     * Metadata language for [setting]: always the interface language, so a screen never mixes French
     * labels with English synopses. The region follows the device when its language matches (a Canadian
     * device in French gets Canadian release dates), else the language's usual region.
     */
    fun content(setting: AppLanguage, deviceTags: List<String>): ContentLanguage {
        val base = when (effective(setting, deviceTags)) {
            AppLanguage.ENGLISH -> ContentLanguage.ENGLISH
            else -> ContentLanguage.FRENCH
        }
        val region = deviceTags
            .firstOrNull { primaryTag(it) == base.code }
            ?.let(::regionTag)
        return if (region != null) base.copy(region = region) else base
    }
}

/** "fr" for "fr-CA", "fr_CA" or "FR"; null for a blank tag. */
internal fun primaryTag(tag: String?): String? =
    tag?.trim()?.substringBefore('-')?.substringBefore('_')?.lowercase()?.takeIf { it.isNotEmpty() }

/** "CA" for "fr-CA" or "fr_CA"; null when the tag has no two-letter region. */
internal fun regionTag(tag: String): String? =
    tag.trim().replace('_', '-').split('-').drop(1)
        .firstOrNull { it.length == 2 && it.all(Char::isLetter) }
        ?.uppercase()
