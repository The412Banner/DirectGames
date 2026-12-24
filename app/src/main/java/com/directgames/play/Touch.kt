package com.directgames.play

import com.directgames.core.Settings
import kotlin.math.abs

/**
 * Fingers become a mouse. Directly: the pointer is where the finger is and the button is held as
 * long as it stays. As a touchpad: moving moves the pointer, a tap clicks, a tap followed by a
 * touch that stays (or a long press) holds the button for dragging. With two fingers in both:
 * a tap is the right button, moving turns the wheel.
 */
class Touch(private val send: (flags: Int, x: Float, y: Float, wheel: Int) -> Unit, private val later: (Long, () -> Unit) -> Unit, private val speed: () -> Float = { Settings.pointerSpeed / 100f }, private val held: () -> Unit = {}) {
    private var pad = false
    private var lastX = 0f; private var lastY = 0f
    private var downX = 0f; private var downY = 0f
    private var downAt = 0L
    private var tapAt = -10_000L
    private var two = false
    private var turned = false
    private var wheelFrom = 0f
    private var button = false
    private var moved = false
    private var touch = 0

    private fun to(x: Float, y: Float) = send(Screen.MOVE or Screen.ABSOLUTE, x, y, 0)
    private fun left(on: Boolean) { if (on != button) { button = on; send(if (on) Screen.LEFT_DOWN else Screen.LEFT_UP, 0f, 0f, 0) } }
    private fun click(down: Int, up: Int) { send(down, 0f, 0f, 0); later(40) { send(up, 0f, 0f, 0) } }

    fun down(x: Float, y: Float, at: Long, touchpad: Boolean) {
        lastX = x; lastY = y; downX = x; downY = y; downAt = at
        two = false; turned = false; moved = false
        pad = touchpad
        val mine = ++touch
        if (!pad) { to(x, y); left(true); return }
        // The second touch of "tap and drag"; lifted again at once it makes a double click.
        if (at - tapAt < 300) { left(true); return }
        later(450) { if (touch == mine && !moved && !two && !button) { left(true); held() } }
    }

    /** Another finger; [y] is the middle of the two. */
    fun second(y: Float) {
        two = true
        wheelFrom = y
        left(false)
    }

    fun move(x: Float, y: Float, middle: Float) {
        if (two) {
            // One notch of the wheel for every 40 points.
            val n = ((middle - wheelFrom) / 40).toInt()
            if (n != 0) { turned = true; wheelFrom += n * 40; send(Screen.WHEEL, 0f, 0f, n * 120) }
            return
        }
        if (abs(x - downX) > 24 || abs(y - downY) > 24) moved = true
        if (!pad) { to(x, y); return }
        // Whole steps only, the rest is kept for the next event.
        val dx = ((x - lastX) * speed()).toInt(); val dy = ((y - lastY) * speed()).toInt()
        if (dx != 0) lastX = x
        if (dy != 0) lastY = y
        if (dx != 0 || dy != 0) send(Screen.MOVE, dx.toFloat(), dy.toFloat(), 0)
    }

    fun up(at: Long) {
        touch++
        when {
            two -> if (!turned && at - downAt < 400) click(Screen.RIGHT_DOWN, Screen.RIGHT_UP)
            button -> left(false)
            !moved && at - downAt < 300 -> { click(Screen.LEFT_DOWN, Screen.LEFT_UP); tapAt = at }
        }
    }

    fun cancel() { touch++; left(false) }
}
