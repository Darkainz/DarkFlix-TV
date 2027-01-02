package com.darkflix.tv.core

import android.app.Application
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Choosing a language leaves the screen size and the text size to the device, which may still change them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "en-rUS-w1280dp-h800dp-land")
class LanguageOverrideTest {

    @Test
    fun `only the language is overridden`() {
        val override = languageOverride("fr")
        assertEquals("fr", override.locales[0].language)
        assertEquals(0f, override.fontScale)
        assertEquals(Configuration.SCREEN_WIDTH_DP_UNDEFINED, override.screenWidthDp)
        assertEquals(Configuration.SCREEN_HEIGHT_DP_UNDEFINED, override.screenHeightDp)
        assertEquals(Configuration.ORIENTATION_UNDEFINED, override.orientation)
    }

    @Test
    fun `the wrapped context keeps the size and text scale of the device`() {
        RuntimeEnvironment.setFontScale(1.3f)
        val wrapped = ApplicationProvider.getApplicationContext<Application>()
            .createConfigurationContext(languageOverride("fr")).resources.configuration
        assertEquals("fr", wrapped.locales[0].language)
        assertEquals(1280, wrapped.screenWidthDp)
        assertEquals(1.3f, wrapped.fontScale)
    }
}
