package com.directgames.play

import android.view.MotionEvent
import com.directgames.core.Settings
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Fingers become a mouse, by Bannerlator's rules (TouchpadView, GPL-3.0). As a touchpad: moving
 * moves the pointer, a tap clicks, a second tap that stays or a long press holds the left button for
 * dragging. Directly: the pointer is where the finger is, and the button is held as long as it stays.
 * With a second finger in both:
 * - it taps, while the first one rests or both come and go: the right button;
 * - close together both turn the wheel;
 * - far apart one rests and the other one drags what is under the pointer: a window by its title,
 *   an edge, a selection.
 */
class Touch(private val send: (flags: Int, x: Float, y: Float, wheel: Int) -> Unit, private val later: (Long, () -> Unit) -> Unit, private val speed: () -> Float = { com.directgames.core.Handling.now.pointerSpeed / 100f }, private val held: () -> Unit = {}) {
    private class Finger(var x: Float, var y: Float, val at: Long) {
        val fromX = x; val fromY = y
        var far = 0f
        fun to(nx: Float, ny: Float) { x = nx; y = ny; far = maxOf(far, hypot(x - fromX, y - fromY)) }
        fun tapped(now: Long) = now - at < TAP && far < STILL
    }

    private companion object {
        /** A finger that moves less has only trembled. */
        const val STILL = 24f
        const val TAP = 250L
        const val LONG = 450L
    }

    private var pad = false
    private var first: Finger? = null
    private var second: Finger? = null
    private var button = false
    /** The left button goes down as soon as something moves: after a long press or tap and touch. */
    private var ready = false
    private var dragging = false
    private var scrolling = false
    /** This touch has done its work; lifting the last finger does nothing more. */
    private var used = false
    private var touch = 0
    private var tapAt = -10_000L; private var tapX = 0f; private var tapY = 0f
    private var restX = 0f; private var restY = 0f; private var restWheel = 0f

    private fun to(x: Float, y: Float) = send(Screen.MOVE or Screen.ABSOLUTE, x, y, 0)
    private fun left(on: Boolean) { if (on != button) { button = on; send(if (on) Screen.LEFT_DOWN else Screen.LEFT_UP, 0f, 0f, 0) } }
    private fun click(down: Int, up: Int) { send(down, 0f, 0f, 0); later(40) { send(up, 0f, 0f, 0) } }

    /** Whole steps only, the rest is kept for the next event. */
    private fun by(dx: Float, dy: Float) {
        restX += dx * speed(); restY += dy * speed()
        val x = restX.toInt(); val y = restY.toInt()
        restX -= x; restY -= y
        if (x != 0 || y != 0) send(Screen.MOVE, x.toFloat(), y.toFloat(), 0)
    }

    fun down(x: Float, y: Float, at: Long, touchpad: Boolean) {
        first = Finger(x, y, at); second = null
        ready = false; dragging = false; scrolling = false; used = false
        restX = 0f; restY = 0f; restWheel = 0f
        pad = touchpad
        val again = at - tapAt < 300
        val mine = ++touch
        if (!pad) {
            // Two taps of a finger never hit the same point, but only that makes a double click.
            if (again && abs(x - tapX) < 48 && abs(y - tapY) < 48) to(tapX, tapY) else { to(x, y); tapX = x; tapY = y }
            left(true)
            return
        }
        // Lifted again at once it is the second click of two; the button must not wait for that.
        if (again) { left(true); dragging = true; return }
        later(LONG) { if (touch == mine && second == null && !used && (first?.far ?: STILL) < STILL) { ready = true; held() } }
    }

    fun second(x: Float, y: Float, at: Long) { if (first != null) { second = Finger(x, y, at); scrolling = false; restWheel = 0f } }

    /** Where both fingers are now, the second one if there is one. [side]: the shorter side of the view. */
    fun move(x: Float, y: Float, x2: Float = 0f, y2: Float = 0f, side: Float = 1080f) {
        val a = first ?: return
        val dx = x - a.x; val dy = y - a.y
        val b = second
        if (b == null) {
            val resting = a.far < STILL
            a.to(x, y)
            if (used) { if (pad && !button) by(dx, dy); return }
            if (pad) { if (ready && a.far >= STILL) { left(true); dragging = true; ready = false }; by(dx, dy) }
            // The second of two taps stays where the first one was.
            else if (!resting || a.far >= STILL || tapX == a.fromX && tapY == a.fromY) to(x, y)
            return
        }
        val dx2 = x2 - b.x; val dy2 = y2 - b.y
        a.to(x, y); b.to(x2, y2)
        if (dragging) { by(dx + dx2, dy + dy2); return }
        if (a.far < STILL && b.far < STILL) return
        val apart = hypot(x - x2, y - y2) >= 0.35f * side
        if (!scrolling && (apart && minOf(a.far, b.far) < STILL || ready || !pad && b.at - a.at > LONG && a.far < STILL)) {
            left(true); dragging = true; used = true; ready = false
            return
        }
        if (apart && !scrolling) return
        // Close together: one notch of the wheel for every 40 points.
        if (button) left(false)
        scrolling = true; used = true
        restWheel += (dy + dy2) / 2
        val n = (restWheel / 40).toInt()
        if (n != 0) { restWheel -= n * 40; send(Screen.WHEEL, 0f, 0f, n * 120) }
    }

    /** One of two fingers has gone, the first or the second. */
    fun fewer(wasFirst: Boolean, at: Long) {
        val a = first ?: return; val b = second ?: return
        val gone = if (wasFirst) a else b
        if (dragging) left(false)
        else if (!scrolling && gone.tapped(at)) { left(false); used = true; click(Screen.RIGHT_DOWN, Screen.RIGHT_UP) }
        else left(false)
        dragging = false; scrolling = false; ready = false; used = true
        first = if (wasFirst) b else a
        second = null
    }

    fun up(at: Long) {
        touch++
        val a = first
        first = null; second = null
        when {
            button -> { left(false); if (!pad && a != null && a.tapped(at)) tapAt = at else tapAt = -10_000L }
            !used && !ready && a != null && a.tapped(at) -> { click(Screen.LEFT_DOWN, Screen.LEFT_UP); tapAt = at }
        }
        ready = false; dragging = false
    }

    private var idA = -1
    private var idB = -1

    /** Android's events; a third finger is left out. */
    fun touch(e: MotionEvent, touchpad: Boolean, side: Float) {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { idA = e.getPointerId(0); idB = -1; down(e.x, e.y, e.eventTime, touchpad) }
            MotionEvent.ACTION_POINTER_DOWN -> if (idB < 0 && e.getPointerId(i) != idA) { idB = e.getPointerId(i); second(e.getX(i), e.getY(i), e.eventTime) }
            MotionEvent.ACTION_MOVE -> {
                val a = e.findPointerIndex(idA); val b = e.findPointerIndex(idB)
                if (a >= 0 && b >= 0) move(e.getX(a), e.getY(a), e.getX(b), e.getY(b), side) else if (a >= 0) move(e.getX(a), e.getY(a))
            }
            MotionEvent.ACTION_POINTER_UP -> when (e.getPointerId(i)) {
                idA -> if (idB >= 0) { fewer(true, e.eventTime); idA = idB; idB = -1 }
                idB -> { fewer(false, e.eventTime); idB = -1 }
            }
            MotionEvent.ACTION_UP -> up(e.eventTime)
            MotionEvent.ACTION_CANCEL -> cancel()
        }
    }

    fun cancel() { touch++; first = null; second = null; ready = false; dragging = false; left(false) }
}
