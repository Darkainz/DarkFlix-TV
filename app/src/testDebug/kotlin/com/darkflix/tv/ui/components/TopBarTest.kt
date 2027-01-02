package com.darkflix.tv.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Search and Settings stay reachable whatever the width and the text size, and Back leaves a page at once by touch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TopBarTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val contentFocus = FocusRequester()

    private fun show(selected: TopLevelDestination, fontScale: Float = 1f) {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                DarkFlixTheme {
                    ProvideFormFactor {
                        TopLevelScaffold(selected = selected, onSelect = {}) {
                            LocalHomeTopBarContent.current?.invoke()
                            Box(Modifier.size(20.dp).focusRequester(contentFocus).focusable())
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertActionsInside() {
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        listOf(TopLevelDestination.SEARCH.label, TopLevelDestination.SETTINGS.label).forEach { label ->
            val bounds = compose.onNodeWithContentDescription(label).getUnclippedBoundsInRoot()
            assertTrue("$label leaves the screen: $bounds", bounds.right <= screen.right)
            assertEquals("$label is squashed", 32f, (bounds.right - bounds.left).value, 0.5f)
        }
    }

    private fun tab(name: String) = compose.onNode(hasText(name) and hasClickAction())

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `an upright tablet shows every tab and both actions`() {
        show(TopLevelDestination.HOME)
        assertActionsInside()
        val search = compose.onNodeWithContentDescription(TopLevelDestination.SEARCH.label).getUnclippedBoundsInRoot()
        TopLevelDestination.entries.take(5).forEach { tab(it.shortLabel).assertIsDisplayed() }
        val last = tab(TopLevelDestination.DOWNLOADS.shortLabel).getUnclippedBoundsInRoot()
        assertTrue("the last tab is cut off: $last, $search", last.right <= search.left)
    }

    @Test
    @Config(qualifiers = TABLET)
    fun `large text on a tablet keeps the actions and scrolls to the active tab`() {
        show(TopLevelDestination.DOWNLOADS, fontScale = 1.5f)
        assertActionsInside()
        val search = compose.onNodeWithContentDescription(TopLevelDestination.SEARCH.label).getUnclippedBoundsInRoot()
        val active = tab(TopLevelDestination.DOWNLOADS.shortLabel).getUnclippedBoundsInRoot()
        assertTrue("the active tab is out of sight: $active", active.right <= search.left)
    }

    @Test
    @Config(qualifiers = TV)
    fun `a television keeps its name and its long labels`() {
        show(TopLevelDestination.HOME)
        assertActionsInside()
        compose.onNodeWithText("DARKFLIX").assertIsDisplayed()
        tab(TopLevelDestination.DOWNLOADS.label).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = TV)
    fun `large text on a television keeps every tab and both actions`() {
        show(TopLevelDestination.HOME, fontScale = 1.3f)
        assertActionsInside()
        val search = compose.onNodeWithContentDescription(TopLevelDestination.SEARCH.label).getUnclippedBoundsInRoot()
        val last = compose.onNode(
            (hasText(TopLevelDestination.DOWNLOADS.label) or hasText(TopLevelDestination.DOWNLOADS.shortLabel)) and
                hasClickAction(),
        ).getUnclippedBoundsInRoot()
        assertTrue("the last tab is cut off: $last, $search", last.right <= search.left)
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `back on a phone is left to the navigation even when the content has the focus`() {
        show(TopLevelDestination.SETTINGS)
        compose.runOnIdle { contentFocus.requestFocus() }
        compose.waitForIdle()
        assertTrue(!compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    @Test
    @Config(qualifiers = PHONE)
    fun `back on the phone home page asks before quitting at the first press`() {
        show(TopLevelDestination.HOME)
        compose.runOnIdle { contentFocus.requestFocus() }
        back()
        compose.onNodeWithText("Quitter").assertExists()
    }

    @Test
    @Config(qualifiers = TV)
    fun `back on a television still goes up to the active tab first`() {
        show(TopLevelDestination.MOVIES)
        compose.runOnIdle { contentFocus.requestFocus() }
        compose.waitForIdle()
        back()
        tab("Films").assertIsFocused()
    }

    private companion object {
        const val TV = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi"
        const val TABLET = "fr-rFR-sw600dp-w600dp-h960dp-port-xhdpi"
        const val PHONE = "fr-rFR-sw360dp-w360dp-h780dp-port-xhdpi"
    }
}
