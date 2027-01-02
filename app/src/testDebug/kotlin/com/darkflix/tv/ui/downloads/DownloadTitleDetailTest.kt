package com.darkflix.tv.ui.downloads

import android.app.Application
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.pressKey
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.ui.components.rememberFocusMemory
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The episodes of a downloaded series can be read and reached on short screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadTitleDetailTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private fun episode(number: Int) = DownloadItem(
        id = "d$number",
        mediaId = "m1",
        seasonId = "s1",
        episodeId = "e$number",
        seasonNumber = 1,
        episodeNumber = number,
        title = "Dark",
        episodeTitle = "Chapitre $number",
        posterUrl = null,
        qualityLabel = null,
        status = DownloadStatus.COMPLETED,
        bytesDownloaded = 100L,
        totalBytes = 100L,
        errorMessage = null,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun show() {
        compose.setContent {
            DarkFlixTheme {
                ProvideFormFactor {
                    val focus = rememberFocusMemory()
                    DownloadTitleDetail(
                        title = DownloadTitle("m1", "Dark", null, null, null, (1..12).map(::episode)),
                        speeds = emptyMap(),
                        focus = focus,
                        onBack = {},
                        onPlay = {},
                        onPause = {},
                        onResume = {},
                        onRetry = {},
                        onDelete = {},
                        onPauseAll = {},
                        onResumeAll = {},
                        onDeleteAll = {},
                    )
                    LaunchedEffect(Unit) { focus.restore() }
                }
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
    }

    private fun card(number: Int) = hasText("Chapitre $number", substring = true) and hasClickAction()

    @Test
    @Config(qualifiers = "fr-rFR-sw360dp-w780dp-h360dp-land-xhdpi")
    fun `a phone on its side can scroll to a whole episode`() {
        show()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Chapitre 8", substring = true))
        compose.waitForIdle()
        val screen = compose.onRoot().getUnclippedBoundsInRoot()
        val bounds = compose.onNode(card(8)).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("episode cut off: $bounds", bounds.top >= screen.top && bounds.bottom <= screen.bottom)
    }

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi")
    fun `the remote starts on the first episode and can climb back to the heading`() {
        // A television scrolls the focused element to a fixed height of the page.
        shadowOf(compose.activity.packageManager).setSystemFeature(PackageManager.FEATURE_LEANBACK, true)
        show()
        compose.onNode(card(1)).assertIsFocused().assertIsDisplayed()
        compose.onAllNodesWithText("Dark").onFirst().assertIsDisplayed()
        repeat(6) { press(Key.DirectionDown) }
        repeat(12) { press(Key.DirectionUp) }
        compose.onNode(hasText("Retour") and hasClickAction()).assertIsFocused()
    }

    @Test
    @Config(qualifiers = "fr-rFR-sw360dp-w780dp-h360dp-land-xhdpi")
    fun `a phone on its side opens on the title`() {
        show()
        compose.onAllNodesWithText("Dark").onFirst().assertIsDisplayed()
    }
}
