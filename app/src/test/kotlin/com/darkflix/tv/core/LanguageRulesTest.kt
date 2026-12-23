package com.darkflix.tv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanguageRulesTest {

    @Test
    fun `stored values and tags map back to the languages`() {
        assertNull(AppLanguage.fromStored(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStored("system"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromStored("en"))
        assertNull("an unknown value is no choice", AppLanguage.fromStored("de"))
        assertEquals(AppLanguage.FRENCH, AppLanguage.fromTag("fr-CA"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag("en_GB"))
        assertNull(AppLanguage.fromTag("ja-JP"))
        AppLanguage.entries.forEach { assertEquals(it, AppLanguage.fromStored(AppLanguage.stored(it))) }
    }

    @Test
    fun `below Android 13 the stored choice wins and French is the default`() {
        assertEquals(LanguageRules.Reconciled(AppLanguage.FRENCH, false), LanguageRules.reconcile(null, null))
        assertEquals(LanguageRules.Reconciled(AppLanguage.ENGLISH, false), LanguageRules.reconcile(AppLanguage.ENGLISH, null))
        assertEquals(LanguageRules.Reconciled(AppLanguage.SYSTEM, false), LanguageRules.reconcile(AppLanguage.SYSTEM, null))
    }

    @Test
    fun `on Android 13 and later the system per-app language is the source of truth`() {
        // First launch: nothing anywhere, French is applied to Android too.
        assertEquals(LanguageRules.Reconciled(AppLanguage.FRENCH, true), LanguageRules.reconcile(null, emptyList()))
        // Set to English in the system settings while French was stored.
        assertEquals(
            LanguageRules.Reconciled(AppLanguage.ENGLISH, false),
            LanguageRules.reconcile(AppLanguage.FRENCH, listOf("en-US")),
        )
        // Reset in the system settings: the app follows the device.
        assertEquals(
            LanguageRules.Reconciled(AppLanguage.SYSTEM, false),
            LanguageRules.reconcile(AppLanguage.ENGLISH, emptyList()),
        )
        // A language the app has no translation for.
        assertEquals(
            LanguageRules.Reconciled(AppLanguage.SYSTEM, false),
            LanguageRules.reconcile(AppLanguage.FRENCH, listOf("de-DE")),
        )
    }

    @Test
    fun `the device language follows the first supported device locale, else French`() {
        assertEquals(AppLanguage.ENGLISH, LanguageRules.effective(AppLanguage.SYSTEM, listOf("de-DE", "en-GB", "fr-FR")))
        assertEquals(AppLanguage.FRENCH, LanguageRules.effective(AppLanguage.SYSTEM, listOf("ja-JP")))
        assertEquals(AppLanguage.FRENCH, LanguageRules.effective(AppLanguage.SYSTEM, emptyList()))
        assertEquals(AppLanguage.ENGLISH, LanguageRules.effective(AppLanguage.ENGLISH, listOf("fr-FR")))
    }

    @Test
    fun `metadata is asked in the interface language with English as the French fallback`() {
        val french = LanguageRules.content(AppLanguage.FRENCH, listOf("en-US"))
        assertEquals("fr-FR", french.tmdbLanguage)
        assertEquals("FR", french.region)
        assertEquals(listOf("fr-FR", "en-US"), french.tmdbLanguages)

        val english = LanguageRules.content(AppLanguage.ENGLISH, listOf("fr-FR"))
        assertEquals("en-US", english.tmdbLanguage)
        assertEquals("US", english.region)
        assertEquals(listOf("en-US"), english.tmdbLanguages)

        assertEquals(ContentLanguage.ENGLISH, LanguageRules.content(AppLanguage.SYSTEM, listOf("en-US")))
    }

    @Test
    fun `the region follows the device when its language matches`() {
        assertEquals("CA", LanguageRules.content(AppLanguage.FRENCH, listOf("fr-CA")).region)
        assertEquals("GB", LanguageRules.content(AppLanguage.ENGLISH, listOf("en_GB")).region)
        assertEquals("FR", LanguageRules.content(AppLanguage.FRENCH, listOf("en-CA")).region)
    }

    @Test
    fun `each language and region has its own cache tag`() {
        val tags = listOf(
            ContentLanguage.FRENCH,
            ContentLanguage.ENGLISH,
            LanguageRules.content(AppLanguage.FRENCH, listOf("fr-CA")),
        ).map { it.cacheTag }
        assertEquals(tags.distinct(), tags)
        assertNotEquals(ContentLanguage.FRENCH.cacheTag, ContentLanguage.ENGLISH.cacheTag)
        assertTrue(ContentLanguage.FRENCH.cacheTag.startsWith("fr"))
        assertFalse(ContentLanguage.ENGLISH.cacheTag.startsWith("fr"))
    }
}
