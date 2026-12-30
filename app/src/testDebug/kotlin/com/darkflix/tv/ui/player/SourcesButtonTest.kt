package com.darkflix.tv.ui.player

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Sources button over a web page: large enough to touch, and out of the way of the film. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SourcesButtonTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var touches by mutableIntStateOf(0)

    private fun button() = compose.onNodeWithContentDescription("Sources")

    private fun pass(milliseconds: Long) {
        compose.mainClock.advanceTimeBy(milliseconds)
        compose.waitForIdle()
    }

    @Test
    fun `it fades after a few seconds and comes back at a touch`() {
        compose.mainClock.autoAdvance = false
        compose.setContent { FadingSourcesButton(touches = touches, onClick = {}) }
        pass(1_000)

        button().assertIsDisplayed()
        button().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)

        pass(6_000)
        button().assertDoesNotExist()

        compose.runOnIdle { touches++ }
        repeat(3) { pass(500) }
        button().assertIsDisplayed()
    }
}
