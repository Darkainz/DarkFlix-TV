package com.darkflix.tv.ui.components

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.ui.library.LibraryTab
import com.darkflix.tv.ui.library.LibraryTabs
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Blocks shared by several screens keep their format and every button on narrow screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-sw360dp-w360dp-h780dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NarrowLayoutTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { DarkFlixTheme { ProvideFormFactor { content() } } }
        compose.waitForIdle()
    }

    private fun assertButtonInside(label: String) {
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val bounds = compose.onNode(hasText(label) and hasClickAction()).getUnclippedBoundsInRoot()
        assertTrue("$label leaves the screen: $bounds", bounds.left >= screen.left && bounds.right <= screen.right)
        assertTrue("$label is squashed: $bounds", bounds.right - bounds.left >= 60.dp)
    }

    private val heat = Media(id = "m1", title = "Heat", type = MediaType.MOVIE)

    @Test
    fun `a poster in a grid cell is two wide for three high`() {
        show { Box(Modifier.width(160.dp)) { MediaPosterCard(media = heat, onClick = {}, width = null) } }
        val bounds = compose.onNode(hasClickAction()).getUnclippedBoundsInRoot()
        assertEquals(160f, (bounds.right - bounds.left).value, 0.6f)
        assertEquals(240f, (bounds.bottom - bounds.top).value, 0.6f)
    }

    @Test
    @Config(qualifiers = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi")
    fun `a focused poster shows all its text in a short grid on a television`() {
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        val second = FocusRequester()
        show {
            LazyVerticalGrid(
                columns = GridCells.Fixed(6),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.width(864.dp).height(313.dp).testTag("grid"),
            ) {
                items(18) { index ->
                    MediaPosterCard(
                        media = heat.copy(id = "m$index", title = "Film $index"),
                        onClick = {},
                        subtitle = "Ligne $index",
                        width = null,
                        modifier = if (index == 6) Modifier.focusRequester(second) else Modifier,
                    )
                }
            }
        }
        compose.runOnIdle { second.requestFocus() }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        val grid = compose.onNodeWithTag("grid").getUnclippedBoundsInRoot()
        val subtitle = compose.onNodeWithText("Ligne 6").getUnclippedBoundsInRoot()
        assertTrue("text cut off: $subtitle in $grid", subtitle.bottom <= grid.bottom + 0.5.dp)
    }

    @Test
    fun `a poster in a row keeps the size of the row`() {
        show { MediaPosterCard(media = heat, onClick = {}) }
        val bounds = compose.onNode(hasClickAction()).getUnclippedBoundsInRoot()
        assertEquals(108f, (bounds.right - bounds.left).value, 0.6f)
        assertEquals(142f, (bounds.bottom - bounds.top).value, 0.6f)
    }

    @Test
    fun `a long error keeps its retry button on a phone`() {
        show { InlineError(message = "Impossible de charger ce contenu. ".repeat(4), onRetry = {}) }
        assertButtonInside("Réessayer")
    }

    @Test
    fun `a short error keeps its retry button on the same line`() {
        show { InlineError(message = "Erreur", onRetry = {}) }
        val message = compose.onNodeWithText("Erreur").getUnclippedBoundsInRoot()
        val button = compose.onNode(hasText("Réessayer") and hasClickAction()).getUnclippedBoundsInRoot()
        assertTrue(button.left >= message.right && button.top < message.bottom)
    }

    private fun showTabs(selected: LibraryTab) = show {
        LibraryTabs(selected, onSelect = {}, focus = rememberFocusMemory(), onClearHistory = {}, onClearRecent = {})
    }

    @Test
    fun `the library tabs and the clear action all fit on a phone`() {
        showTabs(LibraryTab.HISTORY)
        LibraryTab.entries.forEach { assertButtonInside(it.label) }
        compose.onNodeWithText("Effacer l’historique", substring = true).assertIsDisplayed()
        assertButtonInside(compose.activity.getString(com.darkflix.tv.R.string.settings_clear_history))
    }

    @Test
    @Config(qualifiers = "fr-rFR-sw600dp-w600dp-h960dp-port-xhdpi")
    fun `the library tabs and the clear action all fit on an upright tablet`() {
        showTabs(LibraryTab.RECENT)
        LibraryTab.entries.forEach { assertButtonInside(it.label) }
        assertButtonInside(compose.activity.getString(com.darkflix.tv.R.string.clear))
    }
}
