package com.darkflix.tv.desktop.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalComposeUiApi::class)
class PlayerControlsInputTest {
    @Test
    fun aClickInTheMiddleOfTheVideoTogglesPlayback() {
        var toggles = 0
        val scene = ImageComposeScene(400, 300, Density(1f)) {
            Box(Modifier.fillMaxSize()) { VideoClickArea({ toggles++ }, Modifier.fillMaxSize()) }
        }
        try {
            scene.render()
            scene.click(Offset(200f, 150f), PointerButton.Primary, PointerButtons(isPrimaryPressed = true))
            assertEquals(1, toggles)
            // Only the left button: the others have their own uses.
            scene.click(Offset(200f, 150f), PointerButton.Secondary, PointerButtons(isSecondaryPressed = true))
            assertEquals(1, toggles)
        } finally {
            scene.close()
        }
    }

    /** A thin line to look at, and still tall enough to aim at. */
    @Test
    fun aThinSliderIsSetByAClickWellAboveItsLine() {
        var value = 0f
        val scene = ImageComposeScene(200, SLIDER_HEIGHT_PX, Density(1f)) {
            DarkFlixTheme { ThinSlider(value, { value = it }, Modifier.fillMaxSize()) }
        }
        try {
            scene.render()
            scene.click(Offset(150f, 3f), PointerButton.Primary, PointerButtons(isPrimaryPressed = true))
            assertTrue("value=$value", value in 0.6f..0.9f)
        } finally {
            scene.close()
        }
    }

    private fun ImageComposeScene.click(at: Offset, button: PointerButton, pressed: PointerButtons) {
        sendPointerEvent(PointerEventType.Move, at)
        sendPointerEvent(PointerEventType.Press, at, buttons = pressed, button = button)
        render()
        sendPointerEvent(PointerEventType.Release, at, buttons = PointerButtons(), button = button)
        render()
    }

    private companion object {
        const val SLIDER_HEIGHT_PX = 28
    }
}
