package com.darkflix.tv.ui.home

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.FormFactor
import com.darkflix.tv.ui.theme.LocalFormFactor
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val TITLE = "Un titre assez long pour tenir sur deux lignes dans la bannière"
private const val SYNOPSIS = "Un synopsis assez long pour occuper les deux lignes que la bannière lui réserve sous le titre."

/** The home banner keeps its whole text and its buttons, even when its share of the screen is too small. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeroBannerTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val hero = HeroItem(
        Media(
            id = "tmdb:1",
            title = TITLE,
            type = MediaType.MOVIE,
            synopsis = SYNOPSIS,
            releaseYear = 2026,
            rating = 7.8,
            runtimeMinutes = 118,
        ),
    )

    /** The banner as the first item of the home list: the height around it is not bounded. */
    @Composable
    private fun Banner(formFactor: FormFactor, height: Dp) {
        CompositionLocalProvider(LocalFormFactor provides formFactor) {
            DarkFlixTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Box(Modifier.testTag("banner")) {
                        HeroBanner(
                            hero = hero,
                            focus = rememberFocusMemory(),
                            minHeight = height,
                            pageIndex = 0,
                            pageCount = 3,
                            isFavorite = false,
                            onPlay = {},
                            onToggleFavorite = {},
                            onDetails = {},
                        )
                    }
                }
            }
        }
    }

    /** 2712x1220 at density 480, the phone the fault was seen on: the banner gets about 137 dp. */
    @Test
    @Config(qualifiers = "fr-rFR-w904dp-h407dp-land-xxhdpi")
    fun `a phone in landscape shows the whole synopsis and full size buttons`() {
        compose.setContent { Banner(FormFactor.PHONE, height = 137.dp) }

        compose.onNodeWithText(SYNOPSIS).assertHeightIsAtLeast(36.dp)
        compose.onNodeWithText("Lecture").assertHeightIsAtLeast(36.dp)
        // Play, My list and Details; the last two are icons alone on a phone.
        val buttons = compose.onAllNodes(hasClickAction()).assertCountEquals(3)
        repeat(3) { buttons[it].assertHeightIsAtLeast(36.dp) }
        // What that screen leaves between the top bar and the bottom navigation bar.
        val bottom = compose.onNodeWithTag("banner").getUnclippedBoundsInRoot().bottom
        assertTrue("banner is $bottom tall", bottom <= 259.dp)
    }

    @Test
    @Config(qualifiers = "fr-rFR-w960dp-h540dp-land-xhdpi")
    fun `a banner with room to spare keeps the height it is given`() {
        compose.setContent { Banner(FormFactor.TV, height = 420.dp) }

        compose.onNodeWithTag("banner").assertHeightIsEqualTo(420.dp)
        compose.onNodeWithText("Lecture").assertHeightIsAtLeast(36.dp)
    }
}
