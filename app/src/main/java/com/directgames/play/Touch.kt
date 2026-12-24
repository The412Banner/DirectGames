package com.directgames.play

import com.directgames.core.Settings
import kotlin.math.abs

/**
 * Fingers become a mouse. Directly: the pointer is where the finger is and the button is held as
 * long as it stays. As a touchpad: moving moves the pointer, a tap clicks, a tap followed by a
 * touch that stays (or a long press) holds the button for dragging. With two fingers in both:
 * a tap is the right button, moving turns the wheel. Two fingers far apart drag, as in
 * Bannerlator: one rests, the other one moves what is under the pointer. While the first finger
 * holds something already (after a long press, or dragging) a second one drags it from anywhere.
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
    /** The second finger moves what the first one holds; from where, as the sum of both. */
    private var helps = false
    private var wide = false
    /** One of two fingers has gone; the other one means nothing any more. */
    private var over = false
    private var sumX = 0f; private var sumY = 0f
    private var lastTapX = 0f; private var lastTapY = 0f; private var lastTapAt = -10_000L

    private fun to(x: Float, y: Float) = send(Screen.MOVE or Screen.ABSOLUTE, x, y, 0)
    private fun left(on: Boolean) { if (on != button) { button = on; send(if (on) Screen.LEFT_DOWN else Screen.LEFT_UP, 0f, 0f, 0) } }
    private fun click(down: Int, up: Int) { send(down, 0f, 0f, 0); later(40) { send(up, 0f, 0f, 0) } }

    fun down(x: Float, y: Float, at: Long, touchpad: Boolean) {
        lastX = x; lastY = y; downX = x; downY = y; downAt = at
        two = false; turned = false; moved = false; helps = false; wide = false; over = false
        pad = touchpad
        val mine = ++touch
        if (!pad) {
            // Two taps of a finger never hit the same point, but only that makes a double click.
            if (at - lastTapAt < 350 && abs(x - lastTapX) < 48 && abs(y - lastTapY) < 48) to(lastTapX, lastTapY) else { to(x, y); lastTapX = x; lastTapY = y }
            left(true); return
        }
        // The second touch of "tap and drag"; lifted again at once it makes a double click.
        if (at - tapAt < 300) { left(true); return }
        later(450) { if (touch == mine && !moved && !two && !button) { left(true); held() } }
    }

    /** Another finger; [y] is the middle of the two, [allX] and [allY] are the sums of all, [far]: they are far apart. */
    fun second(y: Float, at: Long = 0, allX: Float = 0f, allY: Float = 0f, far: Boolean = false) {
        over = false; sumX = allX; sumY = allY
        if (button && (pad || !moved && at - downAt > 400)) { helps = true; return }
        two = true; wide = far
        wheelFrom = y
        left(false)
    }

    fun move(x: Float, y: Float, middle: Float, allX: Float = x, allY: Float = y) {
        if (over) return
        if (wide && !helps) {
            if (abs(allX - sumX) < 12 && abs(allY - sumY) < 12) return
            // What the pointer is on, or the place the first finger rests at.
            if (!pad) to(downX, downY)
            helps = true; turned = true; sumX = allX; sumY = allY
            left(true)
            return
        }
        if (helps) {
            val dx = ((allX - sumX) * speed()).toInt(); val dy = ((allY - sumY) * speed()).toInt()
            if (dx != 0) sumX = allX
            if (dy != 0) sumY = allY
            if (dx != 0 || dy != 0) { moved = true; send(Screen.MOVE, dx.toFloat(), dy.toFloat(), 0) }
            return
        }
        if (two) {
            // One notch of the wheel for every 40 points.
            val n = ((middle - wheelFrom) / 40).toInt()
            if (n != 0) { turned = true; wheelFrom += n * 40; send(Screen.WHEEL, 0f, 0f, n * 120) }
            return
        }
        if (abs(x - downX) > 24 || abs(y - downY) > 24) moved = true
        if (!pad) { if (moved || lastTapAt < 0 || downAt - lastTapAt >= 350) to(x, y); return }
        // Whole steps only, the rest is kept for the next event.
        val dx = ((x - lastX) * speed()).toInt(); val dy = ((y - lastY) * speed()).toInt()
        if (dx != 0) lastX = x
        if (dy != 0) lastY = y
        if (dx != 0 || dy != 0) send(Screen.MOVE, dx.toFloat(), dy.toFloat(), 0)
    }

    fun up(at: Long) {
        touch++
        lastTapAt = if (!pad && !two && !moved && at - downAt < 300) at else -10_000L
        when {
            two -> if (!turned && at - downAt < 400) click(Screen.RIGHT_DOWN, Screen.RIGHT_UP)
            button -> left(false)
            !moved && at - downAt < 300 -> { click(Screen.LEFT_DOWN, Screen.LEFT_UP); tapAt = at }
        }
    }

    /** One of two fingers has gone: with it goes what they held together. */
    fun fewer() { over = true; wide = false; if (helps) { helps = false; two = true; turned = true; left(false) } }

    fun cancel() { touch++; left(false) }
}
