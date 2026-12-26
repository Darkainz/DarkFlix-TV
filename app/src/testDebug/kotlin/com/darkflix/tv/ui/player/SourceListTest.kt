package com.darkflix.tv.ui.player

import android.app.Application
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Provider groups arrive one by one, and a later one can be ranked above those already shown. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SourceListTest {

    @get:Rule
    val compose = createComposeRule()

    private var groups by mutableStateOf(listOf("StreamBert"))

    @Composable
    private fun Sources() {
        val shown = groups
        SourceList(Modifier.height(300.dp).testTag("list")) {
            shown.forEach { group ->
                item(key = "header:$group") { BasicText(group, Modifier.height(40.dp).testTag(group)) }
                items((0 until 10).toList(), key = { "$group-$it" }) { index ->
                    Box(Modifier.fillMaxWidth().height(50.dp).testTag("$group-$index").focusable())
                }
            }
        }
    }

    private fun insertMovixAbove() {
        groups = listOf("Movix", "StreamBert")
        compose.waitForIdle()
    }

    @Test
    fun `a group inserted above stays in sight until the viewer goes into the list`() {
        compose.setContent { Sources() }

        insertMovixAbove()

        compose.onNodeWithTag("Movix").assertIsDisplayed()
    }

    @Test
    fun `the list no longer moves once a source has had the focus`() {
        compose.setContent { Sources() }
        compose.onNodeWithTag("StreamBert-0").performSemanticsAction(SemanticsActions.RequestFocus)

        insertMovixAbove()

        compose.onNodeWithTag("StreamBert-0").assertIsDisplayed()
        compose.onNodeWithTag("Movix").assertIsNotDisplayed()
    }

    @Test
    fun `the list no longer moves once it has been scrolled by touch`() {
        compose.setContent { Sources() }
        compose.onNodeWithTag("list").performTouchInput { swipeUp() }

        insertMovixAbove()

        compose.onNodeWithTag("Movix").assertIsNotDisplayed()
    }

    @Test
    fun `a list the viewer was browsing is not sent back to the top when restored`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent { Sources() }
        compose.onNodeWithTag("list").performTouchInput { swipeUp() }
        compose.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithTag("StreamBert").assertIsNotDisplayed()
    }
}
