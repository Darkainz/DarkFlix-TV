package com.darkflix.tv.ui.components

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.darkflix.tv.download.DownloadQuality
import com.darkflix.tv.download.DownloadQualityUiState
import com.darkflix.tv.ui.theme.DarkFlixTheme
import com.darkflix.tv.ui.theme.ProvideFormFactor
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** On a TV the download dialog opens on the choice to make, never on "Annuler". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "fr-rFR-sw540dp-w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadDialogTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(DownloadQualityUiState(preparing = true))

    private fun show() {
        compose.setContent {
            DarkFlixTheme { ProvideFormFactor { DownloadQualityDialog(state, onLanguage = {}, onSelect = {}, onDismiss = {}) } }
        }
        compose.waitForIdle()
    }

    private fun becomes(next: DownloadQualityUiState) {
        state = next
        compose.waitForIdle()
    }

    @Test
    fun `the first language takes the focus once the sources are known`() {
        show()
        becomes(DownloadQualityUiState(languages = listOf("MULTI", "VF")))
        compose.onNodeWithText("MULTI").assertIsFocused()
    }

    @Test
    fun `the preselected language takes the focus`() {
        show()
        becomes(
            DownloadQualityUiState(
                languages = listOf("MULTI", "VF"),
                selectedLanguage = "VF",
                options = listOf(DownloadQuality.BEST),
            ),
        )
        compose.onNodeWithText("VF").assertIsFocused()
    }

    @Test
    fun `without languages the first quality takes the focus, named after the source`() {
        show()
        becomes(DownloadQualityUiState(options = listOf(DownloadQuality.UNKNOWN)))
        compose.onNodeWithText("Qualité de la source", substring = true).assertIsFocused()
    }
}
