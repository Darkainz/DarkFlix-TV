package com.darkflix.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged

/** Requests focus without crashing when the target is not attached yet; returns true on success. */
fun FocusRequester.requestFocusSafely(): Boolean = try {
    requestFocus(FocusDirection.Enter)
} catch (notAttached: IllegalStateException) {
    false
}

/**
 * Remembers which item of a screen had the focus, across back navigation (saved state), so that
 * returning to a screen puts the focus back on the card the user left instead of on the rail.
 *
 * Usage: give every focusable item a stable key with [Modifier.focusMemory], mark one item as the
 * default (the screen's initial focus), and call [restore] once the content is displayed.
 */
@Stable
class FocusMemory internal constructor(initialKey: String?) {
    /** Key of the last focused item, or null before the user moved. */
    var lastKey: String? by mutableStateOf(initialKey)
        internal set

    internal val requester = FocusRequester()

    /** True when [key] should carry the requester: the remembered item, or the default one. */
    internal fun isTarget(key: String, isDefault: Boolean): Boolean =
        if (lastKey != null) key == lastKey else isDefault

    /**
     * Gives the focus to the remembered item (or the default one). Waits a few frames for lazy lists to
     * compose; when the remembered item no longer exists, falls back to the default item.
     */
    suspend fun restore() {
        repeat(RETRY_FRAMES) {
            if (requester.requestFocusSafely()) return
            withFrameNanos { }
        }
        if (lastKey != null) {
            lastKey = null
            repeat(RETRY_FRAMES) {
                if (requester.requestFocusSafely()) return
                withFrameNanos { }
            }
        }
    }

    internal companion object {
        const val RETRY_FRAMES = 8
        val Saver: Saver<FocusMemory, String> = Saver(save = { it.lastKey ?: "" }, restore = { FocusMemory(it.ifEmpty { null }) })
    }
}

@Composable
fun rememberFocusMemory(): FocusMemory = rememberSaveable(saver = FocusMemory.Saver) { FocusMemory(null) }

/** Tracks focus of this item under [key]; [isDefault] marks the screen's initial focus target. */
fun Modifier.focusMemory(memory: FocusMemory, key: String, isDefault: Boolean = false): Modifier {
    val withRequester = if (memory.isTarget(key, isDefault)) this.focusRequester(memory.requester) else this
    return withRequester.onFocusChanged { if (it.isFocused) memory.lastKey = key }
}
