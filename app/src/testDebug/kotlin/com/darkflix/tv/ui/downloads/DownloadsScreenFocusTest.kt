package com.darkflix.tv.ui.downloads

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher.Companion.expectValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import com.darkflix.tv.data.library.LibraryRepository
import com.darkflix.tv.domain.model.Media
import com.darkflix.tv.domain.model.MediaType
import com.darkflix.tv.domain.model.ProviderRef
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadRepository
import com.darkflix.tv.download.DownloadStatus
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the remote's focus goes around the dialogs and the selection mode of the downloads list. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsScreenFocusTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val engine = FakeDownloadEngine()
    private val repo = DownloadRepository(FakeDownloadDao(), clock = { 1_000L }).also { it.attachEngine(engine) }

    private fun keep(name: String, status: DownloadStatus = DownloadStatus.COMPLETED) = runBlocking {
        val film = Media(
            id = "a:$name",
            title = name,
            type = MediaType.MOVIE,
            sources = listOf(ProviderRef("a", name)),
        )
        val provider = FakeStreamProvider("a", streamsFor = { listOf(source("a", name).copy(resolverKey = null)) })
        repo.enqueue(film, null, null, DownloadQuality.BEST, managerOf(provider))
        repo.updateFromEngine(film.id, status, 100L, 100L, null)
    }

    private fun complete(name: String) {
        runBlocking { repo.updateFromEngine("a:$name", DownloadStatus.COMPLETED, 100L, 100L, null) }
        settle()
    }

    private fun show(alien: DownloadStatus = DownloadStatus.COMPLETED) {
        keep("Alien", alien)
        keep("Heat")
        val viewModel = DownloadsViewModel(repo, LibraryRepository(FakeLibraryDao()))
        compose.setContent {
            DarkFlixTheme { ProvideFormFactor { DownloadsScreen(viewModel, onPlayDownload = {}) } }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Heat")).fetchSemanticsNodes().isNotEmpty() }
        settle()
    }

    /** Lets the focus requests, which wait a few frames, run. */
    private fun settle() {
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
    }

    /** Sends the key to the topmost window: the dialog when one is open. */
    @OptIn(ExperimentalTestApi::class)
    private fun press(key: Key) {
        val roots = compose.onAllNodes(isRoot())
        roots[roots.fetchSemanticsNodes().lastIndex].performKeyInput { pressKey(key) }
        settle()
    }

    private fun row(name: String) = compose.onNode(hasText(name) and hasClickAction())

    private fun more(name: String) = compose.onNodeWithContentDescription("Plus d’options pour $name")

    @Test
    fun `the menu starts away from Supprimer and gives the focus back`() {
        show()
        row("Alien").assertIsFocused()
        press(Key.DirectionRight)
        more("Alien").assertIsFocused()

        press(Key.DirectionCenter)
        compose.onNodeWithText("Lire").assertIsFocused()

        press(Key.DirectionRight)
        press(Key.DirectionRight)
        compose.onNodeWithText("Fermer").assertIsFocused()
        press(Key.DirectionCenter)
        more("Alien").assertIsFocused()
    }

    @Test
    fun `removing a row moves the focus to its neighbour`() {
        show()
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        press(Key.DirectionRight)
        compose.onNodeWithText("Supprimer").assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNodeWithText("Annuler").assertIsFocused()

        press(Key.DirectionRight)
        press(Key.DirectionCenter)

        assertEquals(listOf("a:Alien"), engine.removed)
        row("Heat").assertIsFocused()
    }

    @Test
    fun `the focus follows a download that finishes`() {
        show(alien = DownloadStatus.PAUSED)
        row("Alien").assertIsFocused()
        press(Key.DirectionRight)

        complete("Alien")

        row("Alien").assertIsFocused()
    }

    @Test
    fun `a menu whose download finishes closes and leaves the focus on the title`() {
        show(alien = DownloadStatus.PAUSED)
        press(Key.DirectionRight)
        press(Key.DirectionRight)
        press(Key.DirectionCenter)
        compose.onNodeWithText("Annuler le téléchargement").assertExists()

        complete("Alien")

        compose.onNodeWithText("Annuler le téléchargement").assertDoesNotExist()
        row("Alien").assertIsFocused()
    }

    @Test
    fun `a checked row is announced as a checked box`() {
        show()
        press(Key.DirectionUp)
        press(Key.DirectionCenter)
        row("Alien").assert(expectValue(SemanticsProperties.Role, Role.Checkbox)).assertIsOff()
        press(Key.DirectionCenter)
        row("Alien").assertIsOn()
    }

    @Test
    fun `selection mode takes the focus and gives it back to Gerer`() {
        show()
        press(Key.DirectionUp)
        compose.onNodeWithText("Gérer").assertIsFocused()
        press(Key.DirectionCenter)
        compose.onNodeWithText("Tout sélectionner").assertIsFocused()

        press(Key.DirectionCenter)
        compose.onNodeWithText("Supprimer (2)").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        settle()

        compose.onNodeWithText("Gérer").assertIsFocused()
    }
}
