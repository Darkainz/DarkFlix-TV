package com.darkflix.tv.ui.downloads

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.FakeDownloadDao
import com.darkflix.tv.download.FakeDownloadEngine
import com.darkflix.tv.playback.FakeLibraryDao
import com.darkflix.tv.playback.FakeStreamProvider
import com.darkflix.tv.playback.managerOf
import com.darkflix.tv.playback.source
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The rows of the downloads list stay readable and touchable on narrow screens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsLayoutTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L })
        .also { it.attachEngine(FakeDownloadEngine()) }

    private fun queue(name: String) = runBlocking {
        val film = Media(id = "a:$name", title = name, type = MediaType.MOVIE, sources = listOf(ProviderRef("a", name)))
        val provider = FakeStreamProvider("a", streamsFor = { listOf(source("a", name).copy(resolverKey = null)) })
        repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(provider))
    }

    private fun show() {
        queue("Alien")
        queue("Heat")
        val viewModel = DownloadsViewModel(repo, LibraryRepository(FakeLibraryDao()))
        compose.setContent {
            DarkFlixTheme { ProvideFormFactor { DownloadsScreen(viewModel, onPlayDownload = {}) } }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Heat")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun row(name: String) = compose.onNode(hasText(name) and hasClickAction()).getUnclippedBoundsInRoot()

    @Test
    @Config(qualifiers = "fr-rFR-sw600dp-w600dp-h960dp-port-xhdpi")
    fun `an upright tablet has one column`() {
        show()
        assertEquals(row("Alien").left, row("Heat").left)
    }

    @Test
    @Config(qualifiers = "fr-rFR-sw800dp-w1280dp-h800dp-land-xhdpi")
    fun `a wide tablet has two columns`() {
        show()
        assertNotEquals(row("Alien").left, row("Heat").left)
        assertEquals(row("Alien").top, row("Heat").top)
    }

    @Test
    @Config(qualifiers = "fr-rFR-sw360dp-w360dp-h780dp-port-xhdpi")
    fun `on a phone the buttons are full size and leave room to the text`() {
        show()
        listOf("Pause Alien", "Plus d’options pour Alien").forEach {
            compose.onNodeWithContentDescription(it).assertWidthIsEqualTo(48.dp).assertHeightIsEqualTo(48.dp)
        }
        val bounds = row("Alien")
        assertTrue(bounds.right - bounds.left >= 210.dp)
    }
}
