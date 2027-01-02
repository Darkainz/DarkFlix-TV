package com.darkflix.tv.ui.player

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.webkit.WebView

/** Where the pointer of [PointerWebView] goes, in pixels. */
internal data class PointerPosition(val x: Float, val y: Float) {
    /**
     * The position one [step] further in the direction of [keyCode], kept inside the page. Null when it is
     * already at that edge, or when the key is not an arrow: the key is then not the pointer's.
     */
    fun moved(keyCode: Int, step: Float, width: Int, height: Int): PointerPosition? {
        val next = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> copy(x = x - step)
            KeyEvent.KEYCODE_DPAD_RIGHT -> copy(x = x + step)
            KeyEvent.KEYCODE_DPAD_UP -> copy(y = y - step)
            KeyEvent.KEYCODE_DPAD_DOWN -> copy(y = y + step)
            else -> return null
        }
        val kept = PointerPosition(
            next.x.coerceIn(0f, width.toFloat().coerceAtLeast(0f)),
            next.y.coerceIn(0f, height.toFloat().coerceAtLeast(0f)),
        )
        return kept.takeIf { it != this }
    }
}

/**
 * A page the viewer can point at with a remote: the arrows cannot enter a frame of another site, where the
 * box to tick is. They move a pointer instead, and OK presses where it is, for as long as it is held. Only
 * ever on the viewer's own keys. At the bottom edge, the down arrow goes on to the buttons below.
 */
@SuppressLint("ViewConstructor")
internal class PointerWebView(context: Context) : WebView(context) {
    private val density = resources.displayMetrics.density
    private var position: PointerPosition? = null
    private var pressedAt: Long? = null

    /** Set by the first arrow or OK key: a finger or a mouse needs no pointer. */
    private var usesRemote = !isInTouchMode

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(0xFF, 0x6B, 0x3D) }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }

    private fun current(): PointerPosition =
        position ?: PointerPosition(width / 2f, height / 2f).also { position = it }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean = when (event.keyCode) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
            press(event)
            true
        }
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
        -> event.action == KeyEvent.ACTION_UP || move(event)
        else -> super.dispatchKeyEvent(event)
    }

    private fun move(event: KeyEvent): Boolean {
        usesRemote = true
        val step = density * if (event.repeatCount > 0) HELD_STEP_DP else STEP_DP
        val next = current().moved(event.keyCode, step, width, height)
        if (next == null) {
            // Only the bottom edge leads somewhere, and not in the same press as the one that reached it.
            return event.keyCode != KeyEvent.KEYCODE_DPAD_DOWN || event.repeatCount > 0
        }
        position = next
        invalidate()
        return true
    }

    private fun press(event: KeyEvent) {
        usesRemote = true
        when {
            event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 -> {
                pressedAt = SystemClock.uptimeMillis()
                touch(MotionEvent.ACTION_DOWN)
            }
            // Cancelled: another window took over while OK was held. The viewer has not released it here.
            event.action == KeyEvent.ACTION_UP ->
                endPress(if (event.isCanceled) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP)
        }
        invalidate()
    }

    private fun endPress(action: Int) {
        if (pressedAt == null) return
        touch(action)
        pressedAt = null
    }

    private fun touch(action: Int) {
        val at = current()
        val motion = MotionEvent.obtain(pressedAt ?: return, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
        motion.source = InputDevice.SOURCE_TOUCHSCREEN
        dispatchTouchEvent(motion)
        motion.recycle()
    }

    override fun onFocusChanged(focused: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(focused, direction, previouslyFocusedRect)
        if (!focused) endPress(MotionEvent.ACTION_CANCEL)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!usesRemote || !isFocused || width == 0) return
        val at = current()
        // The canvas follows the page's scrolling; the pointer does not.
        val x = at.x + scrollX
        val y = at.y + scrollY
        val radius = density * if (pressedAt != null) PRESSED_RADIUS_DP else RADIUS_DP
        canvas.drawCircle(x, y, radius, fill)
        canvas.drawCircle(x, y, radius, outline)
    }

    private companion object {
        const val STEP_DP = 12f
        const val HELD_STEP_DP = 18f
        const val RADIUS_DP = 7f
        const val PRESSED_RADIUS_DP = 5f
    }
}
