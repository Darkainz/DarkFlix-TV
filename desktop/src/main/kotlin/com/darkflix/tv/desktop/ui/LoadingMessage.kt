package com.darkflix.tv.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.darkflix.tv.playback.LOADING_MESSAGE_DELAY_MS
import kotlinx.coroutines.delay

/**
 * Whether to say that the stream is loading: at once until [load] has shown a picture, then only once a
 * wait has lasted [LOADING_MESSAGE_DELAY_MS]. [load] names what is playing; another one starts over, as
 * does the same one opened again, whose length is not [durationKnown] yet.
 */
@Composable
internal fun rememberLoadingMessageShown(buffering: Boolean, load: Any, durationKnown: Boolean): Boolean {
    var pictureShown by remember(load) { mutableStateOf(false) }
    var longWait by remember(load) { mutableStateOf(false) }
    LaunchedEffect(load, buffering, durationKnown) {
        longWait = false
        if (!durationKnown) {
            pictureShown = false
        } else if (!buffering) {
            pictureShown = true
        } else if (pictureShown) {
            delay(LOADING_MESSAGE_DELAY_MS)
            longWait = true
        }
    }
    return buffering && (!durationKnown || !pictureShown || longWait)
}
