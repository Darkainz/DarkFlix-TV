package com.darkflix.tv.ui.player

import android.view.KeyEvent
import com.darkflix.tv.playback.PlaybackFormatting

/**
 * Pure remote-control interaction model of the native player: which key does what depending on the
 * surface that has the focus, when the controls hide, and how far a D-pad seek goes.
 *
 * Nothing here touches Compose or Media3, so it is unit tested on the JVM.
 */

/** The part of the player screen that currently owns the D-pad. */
internal enum class PlaybackFocusSurface {
    /** The bare video: controls hidden. */
    VIDEO,

    /** The seek bar of the visible controls. */
    TIMELINE,

    /** Any other focusable of the visible controls (buttons) or of a dialog (error, end of playback). */
    CONTROLS,

    /** The track settings panel. */
    PANEL,
}

/** Remote keys the player distinguishes. */
internal enum class PlaybackKey {
    SELECT,
    LEFT,
    RIGHT,
    UP,
    DOWN,
    BACK,
    OTHER,
}

/** What the player does for a key; null from [playbackKeyAction] means "let the focus system handle it". */
internal enum class PlaybackKeyAction {
    TOGGLE_PLAYBACK,
    SEEK_BACKWARD,
    SEEK_FORWARD,
    SEEK_TIMELINE_BACKWARD,
    SEEK_TIMELINE_FORWARD,
    REVEAL_CONTROLS,
    CLOSE_PANEL,
    EXIT_PLAYER,
}

/** The facts [shouldAutoHideControls] needs. */
internal data class PlaybackUiState(
    val controlsVisible: Boolean,
    val isPlaying: Boolean,
    val settingsVisible: Boolean,
    val isEnded: Boolean,
    val hasError: Boolean,
)

/** Default length of one D-pad seek step. */
internal const val DEFAULT_SEEK_STEP_MS = 10_000L

/** Key repeats (while the key is held) needed to add one more step to a seek. */
private const val REPEATS_PER_ACCELERATION = 4

/** A held key never seeks more than this many steps at once. */
private const val MAX_SEEK_ACCELERATION = 6

/** Shortest step of a timeline seek. */
private const val MIN_TIMELINE_STEP_MS = 5_000L

/** Maps an Android key code to the [PlaybackKey] it stands for. */
internal fun playbackKeyFor(keyCode: Int): PlaybackKey = when (keyCode) {
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> PlaybackKey.SELECT
    KeyEvent.KEYCODE_DPAD_LEFT -> PlaybackKey.LEFT
    KeyEvent.KEYCODE_DPAD_RIGHT -> PlaybackKey.RIGHT
    KeyEvent.KEYCODE_DPAD_UP -> PlaybackKey.UP
    KeyEvent.KEYCODE_DPAD_DOWN -> PlaybackKey.DOWN
    KeyEvent.KEYCODE_BACK -> PlaybackKey.BACK
    else -> PlaybackKey.OTHER
}

/**
 * The surface that owns the D-pad. A dialog ([blockingOverlay]: error, end of playback) is a
 * [PlaybackFocusSurface.CONTROLS] surface: its buttons handle their own keys. The timeline only counts
 * while the controls are shown.
 */
internal fun focusSurface(
    settingsVisible: Boolean,
    controlsVisible: Boolean,
    timelineFocused: Boolean,
    blockingOverlay: Boolean = false,
): PlaybackFocusSurface = when {
    blockingOverlay -> PlaybackFocusSurface.CONTROLS
    settingsVisible -> PlaybackFocusSurface.PANEL
    !controlsVisible -> PlaybackFocusSurface.VIDEO
    timelineFocused -> PlaybackFocusSurface.TIMELINE
    else -> PlaybackFocusSurface.CONTROLS
}

/**
 * Action of [key] when [surface] has the focus, or null to let the normal focus navigation and the
 * focused button handle it. Back closes the panel first and leaves the player otherwise.
 */
internal fun playbackKeyAction(
    key: PlaybackKey,
    surface: PlaybackFocusSurface,
    settingsVisible: Boolean,
): PlaybackKeyAction? = when (key) {
    PlaybackKey.BACK -> if (settingsVisible) PlaybackKeyAction.CLOSE_PANEL else PlaybackKeyAction.EXIT_PLAYER

    PlaybackKey.SELECT -> if (surface == PlaybackFocusSurface.VIDEO) PlaybackKeyAction.TOGGLE_PLAYBACK else null

    PlaybackKey.LEFT -> when (surface) {
        PlaybackFocusSurface.VIDEO -> PlaybackKeyAction.SEEK_BACKWARD
        PlaybackFocusSurface.TIMELINE -> PlaybackKeyAction.SEEK_TIMELINE_BACKWARD
        PlaybackFocusSurface.CONTROLS, PlaybackFocusSurface.PANEL -> null
    }

    PlaybackKey.RIGHT -> when (surface) {
        PlaybackFocusSurface.VIDEO -> PlaybackKeyAction.SEEK_FORWARD
        PlaybackFocusSurface.TIMELINE -> PlaybackKeyAction.SEEK_TIMELINE_FORWARD
        PlaybackFocusSurface.CONTROLS, PlaybackFocusSurface.PANEL -> null
    }

    PlaybackKey.UP, PlaybackKey.DOWN ->
        if (surface == PlaybackFocusSurface.VIDEO) PlaybackKeyAction.REVEAL_CONTROLS else null

    PlaybackKey.OTHER -> null
}

/**
 * The controls hide by themselves only while the video plays undisturbed: never over the settings
 * panel, an error or the end-of-playback dialog, and never while paused.
 */
internal fun shouldAutoHideControls(state: PlaybackUiState): Boolean =
    state.controlsVisible && state.isPlaying && !state.settingsVisible && !state.isEnded && !state.hasError

/** Base step of a timeline seek: 1 % of the duration, at least 5 s. */
internal fun timelineStepMs(durationMs: Long): Long =
    (durationMs / 100).coerceAtLeast(MIN_TIMELINE_STEP_MS)

/**
 * Position reached by one D-pad seek. [direction] is the sign of the move (0 stays in place) and
 * [repeatCount] the key-repeat count of the event: every [REPEATS_PER_ACCELERATION] repeats add one
 * [baseStepMs], up to [MAX_SEEK_ACCELERATION] steps. Never below 0, and never beyond [durationMs] when
 * it is known; with an unknown duration the target is only bounded by [Long.MAX_VALUE].
 */
internal fun seekTarget(
    currentPositionMs: Long,
    durationMs: Long,
    direction: Int,
    repeatCount: Int = 0,
    baseStepMs: Long = DEFAULT_SEEK_STEP_MS,
): Long {
    val position = currentPositionMs.coerceAtLeast(0L)
    val step = acceleratedStep(baseStepMs, repeatCount)
    val target = when {
        direction < 0 -> (position - step).coerceAtLeast(0L)
        direction > 0 -> if (position > Long.MAX_VALUE - step) Long.MAX_VALUE else position + step
        else -> position
    }
    return if (PlaybackFormatting.isKnownDuration(durationMs)) target.coerceAtMost(durationMs) else target
}

private fun acceleratedStep(baseStepMs: Long, repeatCount: Int): Long {
    val acceleration = (1 + repeatCount.coerceAtLeast(0) / REPEATS_PER_ACCELERATION).coerceAtMost(MAX_SEEK_ACCELERATION)
    val step = baseStepMs.coerceAtLeast(0L)
    return if (step > Long.MAX_VALUE / acceleration) Long.MAX_VALUE else step * acceleration
}
