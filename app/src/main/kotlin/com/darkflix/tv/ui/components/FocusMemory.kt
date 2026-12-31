package com.darkflix.tv.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    /**
     * Key of the last focused item, or null before the user moved. Not observable: it changes on every
     * D-pad press and must not recompose the cards.
     */
    var lastKey: String? = initialKey
        internal set

    /** Key of the item that holds the focus right now, or null when none of this screen's items does. */
    var focusedKey: String? = null
        private set

    internal fun onItemFocus(key: String, focused: Boolean) {
        if (focused) {
            lastKey = key
            focusedKey = key
        } else if (focusedKey == key) {
            focusedKey = null
        }
    }

    /** Key that carries the requester; follows [lastKey] only when [restore] runs. */
    private var targetKey: String? by mutableStateOf(initialKey)

    internal val requester = FocusRequester()

    /** True when [key] should carry the requester: the remembered item, or the default one. */
    internal fun isTarget(key: String, isDefault: Boolean): Boolean =
        if (targetKey != null) key == targetKey else isDefault

    /**
     * Gives the focus to the remembered item (or the default one). Waits a few frames for lazy lists to
     * compose; when the remembered item no longer exists, falls back to the default item.
     */
    suspend fun restore() {
        targetKey = lastKey
        repeat(RETRY_FRAMES) {
            if (requester.requestFocusSafely()) {
                keepRestored()
                return
            }
            withFrameNanos { }
        }
        if (lastKey != null) {
            lastKey = null
            targetKey = null
            repeat(RETRY_FRAMES) {
                if (requester.requestFocusSafely()) return
                withFrameNanos { }
            }
        }
    }

    /**
     * Moves the focus to the item under [key] after an action on this screen (the one that had it is
     * leaving, or a dialog closed). Asks only until it succeeds, so the user can move on at once.
     */
    suspend fun moveTo(key: String) {
        targetKey = key
        // Let the requester reach the new item, and a closing dialog hand the focus back, before asking.
        repeat(2) { withFrameNanos { } }
        lastKey = key
        repeat(RETRY_FRAMES) {
            if (requester.requestFocusSafely()) return
            withFrameNanos { }
        }
        lastKey = null
        restore()
    }

    /**
     * Coming back from a screen that is still leaving, that screen takes the focus again once the item
     * is restored. While the user has not moved on to another item of this screen, hands it back until
     * the leaving screen is gone.
     */
    private suspend fun keepRestored() {
        val restored = lastKey ?: return
        val until = System.nanoTime() + SETTLE_NANOS
        while (System.nanoTime() < until) {
            withFrameNanos { }
            if (lastKey != restored) return
            if (focusedKey != restored) requester.requestFocusSafely()
        }
    }

    internal companion object {
        const val RETRY_FRAMES = 8
        const val SETTLE_NANOS = 1_200_000_000L
        val Saver: Saver<FocusMemory, String> = Saver(save = { it.lastKey ?: "" }, restore = { FocusMemory(it.ifEmpty { null }) })
    }
}

@Composable
fun rememberFocusMemory(): FocusMemory = rememberSaveable(saver = FocusMemory.Saver) { FocusMemory(null) }

/** Tracks focus of this item under [key]; [isDefault] marks the screen's initial focus target. */
@Composable
fun Modifier.focusMemory(memory: FocusMemory, key: String, isDefault: Boolean = false): Modifier {
    val withRequester = if (memory.isTarget(key, isDefault)) this.focusRequester(memory.requester) else this
    // Remembered, so that the modifier compares equal and the card can be skipped on recomposition.
    val track = remember(memory, key) { Modifier.onFocusChanged { memory.onItemFocus(key, it.isFocused) } }
    return withRequester.then(track)
}
