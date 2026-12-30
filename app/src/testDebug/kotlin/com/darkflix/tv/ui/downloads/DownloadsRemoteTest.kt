package com.darkflix.tv.ui.downloads

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The buttons of a download card must be reachable with a TV remote, not only by touch. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsRemoteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var opened = 0
    private var removed = 0

    private fun item(status: DownloadStatus) = DownloadItem(
        id = "d1",
        mediaId = "m1",
        seasonId = null,
        episodeId = null,
        seasonNumber = null,
        episodeNumber = null,
        title = "Heat",
        episodeTitle = null,
        posterUrl = null,
        qualityLabel = null,
        status = status,
        bytesDownloaded = 0L,
        totalBytes = -1L,
        errorMessage = null,
        createdAt = 0L,
        updatedAt = 0L,
    )

    private fun title(status: DownloadStatus) = DownloadTitle("m1", "Heat", null, null, null, listOf(item(status)))

    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) {
        compose.onRoot().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    /** Down from the card to its first button, right to the second, OK. */
    private fun removeWithTheRemote(label: String) {
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        press(Key.DirectionRight)
        compose.onNodeWithText(label).assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, removed)
        assertEquals(0, opened)
    }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent { DarkFlixTheme { ProvideFormFactor { content() } } }
        compose.waitForIdle()
    }

    @Test
    fun `an active title card lets the remote reach its buttons`() {
        show {
            ActiveTitleCard(
                title = title(DownloadStatus.PAUSED),
                speedBytesPerSecond = 0L,
                onOpen = { opened++ },
                onPause = {},
                onResume = {},
                onRetry = {},
                onCancel = { removed++ },
            )
        }
        removeWithTheRemote("Annuler")
    }

    @Test
    fun `down from an active card lands on Pause, not on Annuler`() {
        show {
            ActiveTitleCard(
                title = title(DownloadStatus.DOWNLOADING),
                speedBytesPerSecond = 0L,
                onOpen = {},
                onPause = {},
                onResume = {},
                onRetry = {},
                onCancel = {},
            )
        }
        press(Key.DirectionDown)
        press(Key.DirectionDown)
        compose.onNodeWithText("Pause").assertIsFocused()
    }

    @Test
    fun `a downloaded title card lets the remote reach its buttons`() {
        show {
            DownloadedTitleCard(
                title = title(DownloadStatus.COMPLETED),
                onOpen = { opened++ },
                onPlay = {},
                onDelete = { removed++ },
            )
        }
        removeWithTheRemote("Supprimer")
    }

    @Test
    fun `an episode card lets the remote reach its buttons`() {
        show {
            DownloadEpisodeCard(
                item = item(DownloadStatus.COMPLETED),
                title = title(DownloadStatus.COMPLETED),
                speedBytesPerSecond = 0L,
                onPlay = {},
                onPause = {},
                onResume = {},
                onRetry = {},
                onDelete = { removed++ },
            )
        }
        removeWithTheRemote("Supprimer")
    }
}
