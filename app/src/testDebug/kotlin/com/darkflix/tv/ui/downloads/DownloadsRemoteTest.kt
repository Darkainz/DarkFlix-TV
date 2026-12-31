package com.darkflix.tv.ui.downloads

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.darkflix.tv.download.DownloadItem
import com.darkflix.tv.download.DownloadStatus
import com.darkflix.tv.ui.components.rememberFocusMemory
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

    private fun list(status: DownloadStatus, onMore: () -> Unit = {}, onPause: () -> Unit = {}) {
        val active = status != DownloadStatus.COMPLETED
        val rows = listOf(DownloadRow(title(status), active))
        show {
            val focus = rememberFocusMemory()
            DownloadsOverview(
                model = DownloadsOverviewModel(
                    state = DownloadsUiState(),
                    rows = rows,
                    categories = listOf(DownloadCategory.FILMS),
                    category = null,
                    selecting = false,
                    selected = emptySet(),
                ),
                actions = DownloadsOverviewActions(
                    onFilter = {},
                    onManage = {},
                    onSelectAll = {},
                    onDeleteSelected = {},
                    onDone = {},
                    onClick = { opened++ },
                    onMore = { onMore() },
                    onPause = { onPause() },
                    onResume = {},
                    onRetry = {},
                ),
                focus = focus,
                gridState = rememberLazyGridState(),
            )
            LaunchedEffect(Unit) { focus.restore() }
        }
    }

    @Test
    fun `the remote goes from a row to its pause and more buttons`() {
        var paused = 0
        list(DownloadStatus.DOWNLOADING, onMore = { removed++ }, onPause = { paused++ })
        press(Key.DirectionRight)
        compose.onNodeWithContentDescription("Pause Heat").assertIsFocused()
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        compose.onNodeWithContentDescription("Plus d’options pour Heat").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, paused)
        assertEquals(1, removed)
        assertEquals(0, opened)
    }

    @Test
    fun `a finished row lets the remote reach its more button`() {
        list(DownloadStatus.COMPLETED, onMore = { removed++ })
        press(Key.DirectionRight)
        compose.onNodeWithContentDescription("Plus d’options pour Heat").assertIsFocused()
        press(Key.DirectionCenter)
        assertEquals(1, removed)
        assertEquals(0, opened)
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
