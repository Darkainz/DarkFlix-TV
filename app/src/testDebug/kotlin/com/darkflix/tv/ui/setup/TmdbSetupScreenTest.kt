package com.darkflix.tv.ui.setup

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import com.darkflix.tv.core.SetupState
import com.darkflix.tv.provider.InMemoryProviderSettings
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val PHONE_LANDSCAPE = "fr-rFR-sw407dp-w904dp-h407dp-land-480dpi"
private const val PHONE_PORTRAIT = "fr-rFR-sw407dp-w407dp-h904dp-port-480dpi"
private const val TELEVISION = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi"

private const val WINDOW = "window"

/** Status bar and gesture bar of a phone in landscape. */
private val LANDSCAPE_BARS = PaddingValues(top = 32.dp, bottom = 24.dp)

/** The first-launch screen: both ways out of it must be reachable, whatever the height of the window. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TmdbSetupScreenTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private class FreshSetupState : SetupState {
        override var isTmdbSetupCompleted = false
        override fun markTmdbSetupCompleted() {
            isTmdbSetupCompleted = true
        }
    }

    /** [bars] stands for the safe-drawing insets MainActivity pads the app with; a TV has none. */
    private fun show(bars: PaddingValues = PaddingValues()) {
        val viewModel = TmdbSetupViewModel(InMemoryProviderSettings(), FreshSetupState(), Dispatchers.Unconfined)
        compose.setContent {
            DarkFlixTheme {
                ProvideFormFactor {
                    Box(Modifier.fillMaxSize().padding(bars).testTag(WINDOW)) {
                        TmdbSetupScreen(viewModel, onFinished = {})
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun save() = compose.onNodeWithText("Enregistrer")

    private fun skip() = compose.onNodeWithText("Continuer sans TMDB")

    private fun SemanticsNodeInteraction.assertEntirelyOnScreen() {
        assertIsDisplayed()
        val screen = compose.onNodeWithTag(WINDOW).getUnclippedBoundsInRoot()
        val bounds = getUnclippedBoundsInRoot()
        assertTrue("$bounds is not within $screen", bounds.top >= screen.top && bounds.bottom <= screen.bottom)
    }

    @Test
    @Config(qualifiers = PHONE_LANDSCAPE)
    fun `a swipe brings both buttons on screen on a phone held in landscape`() {
        show(LANDSCAPE_BARS)

        compose.onNodeWithTag(WINDOW).performTouchInput { swipeUp(startY = centerY, endY = top) }
        compose.waitForIdle()

        save().assertEntirelyOnScreen()
        skip().assertEntirelyOnScreen()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    @Config(qualifiers = PHONE_LANDSCAPE)
    fun `the D-pad goes down to the buttons and brings them on screen`() {
        show(LANDSCAPE_BARS)

        compose.onRoot().performKeyInput { pressKey(Key.DirectionDown) }
        compose.waitForIdle()

        // Saving is disabled while the field is empty, so the way on is the only button to take focus.
        skip().assertIsFocused()
        skip().assertEntirelyOnScreen()
    }

    @Test
    @Config(qualifiers = PHONE_PORTRAIT)
    fun `both buttons show without scrolling on a phone held upright`() {
        show()

        save().assertEntirelyOnScreen()
        skip().assertEntirelyOnScreen()
    }

    @Test
    @Config(qualifiers = TELEVISION)
    fun `both buttons show without scrolling on a television`() {
        show()

        compose.onNodeWithText("DARKFLIX").assertEntirelyOnScreen()
        save().assertEntirelyOnScreen()
        skip().assertEntirelyOnScreen()
    }
}
