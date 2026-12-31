package com.darkflix.tv.ui.details

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.width
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.ui.components.UiState
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** On a phone held upright every action of a film stays on screen with its name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-w360dp-h780dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailsActionsTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the four film actions wrap instead of leaving the screen`() {
        val media = Media(id = "m1", title = "Heat", type = MediaType.MOVIE)
        val state = DetailsUiState(media = UiState.Content(media), sourceNames = listOf("TMDB"))
        compose.setContent {
            DarkFlixTheme { ProvideFormFactor { ActionsRow(media, state, rememberFocusMemory(), {}, {}, {}, {}) } }
        }
        compose.waitForIdle()
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        listOf("Lecture", "Ma liste", "Télécharger", "Sources").forEach { label ->
            val bounds = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
            assertTrue("$label is cut off", bounds.right <= screen.right)
            assertTrue("$label is squashed", bounds.width.value > 60f)
        }
    }
}
