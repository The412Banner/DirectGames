package com.directgames.play

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.directgames.core.Handling
import com.directgames.core.Settings
import kotlin.math.hypot

/**
 * The buttons over the game. Every control is a small view of its own and a stick's cap only moves,
 * so playing never draws the whole screen anew.
 */
@SuppressLint("ViewConstructor")
class OnScreen(context: Context, private val send: (PadState) -> Unit, private val free: Touch, private val touchpad: () -> Boolean, private val type: () -> Unit = {}, private val menu: () -> Unit) : FrameLayout(context) {
    companion object {
        /** On the bare desktop the buttons would lie over its icons; a game started there needs them like any other. */
        fun fits(desktop: Boolean, drawing: Boolean) = !desktop || drawing

        /** By the user's [choice]; without one, when there is nothing else to play with. */
        fun wanted(choice: String, controller: Boolean, mouseAndKeys: () -> Boolean) = when (choice) { "on" -> true; "off" -> false; else -> !controller && !mouseAndKeys() }
    }

    private val dp = resources.displayMetrics.density
    private val fingers = Fingers(emptyList(), { keys(it); send(it); show() }, { performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }, menu, ::aim)
    private val faces = LinkedHashMap<String, Face>()
    private val caps = HashMap<String, Cap>()
    private val strangers = ArrayList<Int>()

    /** Where a finger goes that is on none of them, instead of being a mouse: x, y and whether it is down. */
    var direct: ((Float, Float, Boolean) -> Unit)? = null

    var layout: Layout = Layout.of(null)
        set(v) { field = v; build() }

    // ---- keys and mouse

    private var held = emptySet<Int>()
    private var restX = 0f
    private var restY = 0f

    private fun keys(s: PadState) {
        for (k in held - s.keys) tell(k, false)
        for (k in s.keys - held) tell(k, true)
        held = s.keys
        if ((s.pushX != 0f || s.pushY != 0f) && !pushing) { pushing = true; post(push) }
    }

    private fun tell(k: Int, on: Boolean) { if (k != Act.TYPE) Inputs.press(k, on) else if (on) type() }

    /** A stick that moves the pointer goes on doing so while it is held. */
    private var pushing = false
    private val push = object : Runnable {
        override fun run() {
            val s = fingers.state
            if (s.pushX == 0f && s.pushY == 0f) { pushing = false; return }
            aim(s.pushX * 5f, s.pushY * 5f)
            postDelayed(this, 8)
        }
    }

    private fun aim(dx: Float, dy: Float) {
        // Whole steps only; what is left counts next time.
        restX += dx * dp * Handling.now.pointerSpeed / 100f; restY += dy * dp * Handling.now.pointerSpeed / 100f
        val x = restX.toInt(); val y = restY.toInt()
        restX -= x; restY -= y
        if (x != 0 || y != 0) Inputs.pointer(Screen.MOVE, x.toFloat(), y.toFloat(), 0)
    }

    // ---- changing them

    /** The controls are being changed; nothing goes to the game. */
    var editing = false
        set(v) { field = v; fingers.release(); chosen = null; build() }
    /** The control that was tapped, by its place in the layout. */
    var onPick: (Int) -> Unit = {}
    /** A control was put somewhere else. */
    var onMove: (Int, Float, Float) -> Unit = { _, _, _ -> }
    var chosen: Int? = null
        set(v) { field = v; for (f in faces.values) f.chosen = f.control.id == "$v" }
    private var dragged: Control? = null
    private var grabX = 0f
    private var grabY = 0f

    init { clipChildren = false; clipToPadding = false; isMotionEventSplittingEnabled = false }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) { super.onSizeChanged(w, h, oldW, oldH); post { build() } }

    val sizeDp get() = width / dp to height / dp

    /** Makes all controls anew, after a change of size, place or layout. */
    fun build() {
        if (width == 0 || height == 0) return
        removeAllViews(); faces.clear(); caps.clear()
        fingers.controls = layout.controls(width / dp, height / dp, Handling.now.touchSize / 100f).filter { !editing || it.kind != Kind.MENU }
        alpha = if (editing) 1f else Handling.now.touchOpacity / 100f
        for (c in fingers.controls) {
            faces[c.id] = Face(context, c, dp, drawn(c.drawing.picture), layout.accent ?: c.colour).also { it.frame = editing; it.chosen = c.id == "$chosen"; put(it, c, c.wide) }
            if (c.kind == Kind.STICK) caps[c.id] = Cap(context, c, dp, drawn(c.drawing.knob), layout.accent ?: c.colour).also { put(it, c, 0f) }
        }
    }

    private fun drawn(id: Int) = if (id == 0) null else Pictures.of(context, layout, id)

    private fun put(v: View, c: Control, wide: Float) {
        // Room for the shadow around it.
        val halfW = ((c.r * 1.25f + wide) * dp).toInt(); val halfH = (c.r * 1.25f * dp).toInt()
        addView(v, LayoutParams(halfW * 2, halfH * 2).apply { leftMargin = (c.x * dp).toInt() - halfW; topMargin = (c.y * dp).toInt() - halfH })
    }

    private fun show() {
        val down = fingers.down
        for ((id, f) in faces) f.press(id in down, if (f.control.kind == Kind.CROSS) fingers.cross(id) else 0)
        for ((id, cap) in caps) {
            val c = cap.control
            val (mx, my) = fingers.middle(id) ?: (c.x to c.y)
            val dx = (mx - c.x) * dp; val dy = (my - c.y) * dp
            faces[id]?.let { it.translationX = dx; it.translationY = dy }
            val reach = c.r * 0.42f * dp
            val (px, py) = fingers.push(id)
            cap.translationX = dx + px * reach
            cap.translationY = dy + py * reach
        }
    }

    fun release() { fingers.release(); if (strangers.isNotEmpty()) { strangers.clear(); direct?.invoke(-1f, -1f, false); free.cancel() } }

    override fun onInterceptTouchEvent(e: MotionEvent) = true

    /** A real mouse goes past the buttons, to the game. */
    override fun dispatchTouchEvent(e: MotionEvent) = if (e.isFromSource(InputDevice.SOURCE_MOUSE) && !editing) false else super.dispatchTouchEvent(e)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (editing) { edit(e); return true }
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val id = e.getPointerId(i)
                // What is no control goes to the game as a mouse.
                if (!fingers.down(id, e.getX(i) / dp, e.getY(i) / dp)) {
                    strangers += id
                    val d = direct
                    if (d != null) { if (strangers.size == 1) d(e.getX(i), e.getY(i), true) } else if (strangers.size == 1) free.down(e.getX(i), e.getY(i), e.eventTime, touchpad()) else if (strangers.size == 2) free.second(e.getX(i), e.getY(i), e.eventTime)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                for (n in 0 until e.pointerCount) if (e.getPointerId(n) !in strangers) fingers.move(e.getPointerId(n), e.getX(n) / dp, e.getY(n) / dp)
                val at = strangers.take(2).map { e.findPointerIndex(it) }.filter { it >= 0 }
                val d = direct
                if (d != null) at.firstOrNull()?.let { d(e.getX(it), e.getY(it), true) }
                else if (at.size == 2) free.move(e.getX(at[0]), e.getY(at[0]), e.getX(at[1]), e.getY(at[1]), minOf(width, height).toFloat())
                else if (at.size == 1) free.move(e.getX(at[0]), e.getY(at[0]))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val id = e.getPointerId(i)
                if (id in strangers) { val n = strangers.indexOf(id); strangers -= id; val d = direct; if (d != null) { if (strangers.isEmpty()) d(e.getX(i), e.getY(i), false) } else if (strangers.isEmpty()) free.up(e.eventTime) else if (n < 2) free.fewer(n == 0, e.eventTime) } else fingers.up(id)
            }
            MotionEvent.ACTION_CANCEL -> release()
        }
        return true
    }


    private fun edit(e: MotionEvent) {
        val x = e.x / dp; val y = e.y / dp
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { dragged = fingers.controls.minByOrNull { it.away(x, y) }?.takeIf { it.away(x, y) < 1.4f }; grabX = x; grabY = y; chosen = dragged?.id?.toIntOrNull() }
            MotionEvent.ACTION_MOVE -> dragged?.let { c -> for (v in listOfNotNull(faces[c.id], caps[c.id])) { v.translationX = (x - grabX) * dp; v.translationY = (y - grabY) * dp } }
            MotionEvent.ACTION_UP -> {
                val c = dragged ?: return
                dragged = null
                val n = c.id.toIntOrNull() ?: return
                if (hypot(x - grabX, y - grabY) < 5f) { onPick(n); return }
                val (w, h) = sizeDp
                onMove(n, ((c.x + x - grabX) / w).coerceIn(0.01f, 0.99f), ((c.y + y - grabY) / h).coerceIn(0.01f, 0.99f))
            }
        }
    }

    // ---- looks

    private open class Piece(context: Context, val control: Control, val dp: Float) : View(context) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val r = control.r * dp
        val box = RectF()

        fun round(c: Canvas, cx: Float, cy: Float, halfW: Float, halfH: Float, p: Paint) { box.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH); c.drawRoundRect(box, halfH * control.corner, halfH * control.corner, p) }
        // A paint's own colour weakens its gradients, so it has to be solid first.
        fun fade(top: Float, bottom: Float, a: Int, b: Int) { fill.color = Color.BLACK; fill.shader = LinearGradient(0f, top, 0f, bottom, a, b, Shader.TileMode.CLAMP) }
        fun glow(x: Float, y: Float, radius: Float, vararg colours: Int) { fill.color = Color.BLACK; fill.shader = RadialGradient(x, y, radius, colours, null, Shader.TileMode.CLAMP) }

        private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun picture(c: Canvas, b: Bitmap, cx: Float, cy: Float, size: Float, colours: PorterDuffColorFilter?) {
            val (halfW, halfH) = control.fit(b.width, b.height)
            box.set(cx - halfW * dp * size, cy - halfH * dp * size, cx + halfW * dp * size, cy + halfH * dp * size)
            ink.colorFilter = colours
            c.drawBitmap(b, null, box, ink)
        }

        /** The soft shadow a raised part throws on the case. */
        fun shadow(c: Canvas, cx: Float, cy: Float, halfW: Float, halfH: Float) {
            fill.shader = null
            for (i in 5 downTo 1) { fill.color = Color.argb(20, 0, 0, 0); round(c, cx, cy + r * 0.07f, halfW + i * r * 0.035f, halfH + i * r * 0.035f, fill) }
        }
    }

    /** A button, trigger, cross, menu key, or the dish of a stick. */
    private class Face(context: Context, control: Control, dp: Float, private val picture: Bitmap?, tint: Int) : Piece(context, control, dp) {
        private val rest = if (control.drawing.tinted) PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN) else null
        /** Alone it has no button around it to light up. */
        private val lit = if (control.drawing.tinted) PorterDuffColorFilter(0xFF22D3EE.toInt(), PorterDuff.Mode.SRC_IN) else PorterDuffColorFilter(0x6022D3EE, PorterDuff.Mode.SRC_ATOP)
        private var on = false
        private var cross = 0
        var frame = false; set(v) { field = v; invalidate() }
        var chosen = false; set(v) { if (v != field) { field = v; invalidate() } }

        fun press(now: Boolean, directions: Int) { if (now != on || directions != cross) { on = now; cross = directions; invalidate() } }

        private val act = control.acts.singleOrNull() ?: 0
        private val colour = control.colour
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) }

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f
            when (control.kind) {
                Kind.STICK -> if (picture != null) picture(c, picture, cx, cy, 1f, rest) else dish(c, cx, cy)
                Kind.CROSS -> cross(c, cx, cy)
                else -> key(c, cx, cy, control.wide * dp)
            }
            if (frame) { line.color = if (chosen) 0xFF22D3EE.toInt() else 0x66FFFFFF; line.strokeWidth = (if (chosen) 2.5f else 1f) * dp; round(c, cx, cy, r * 1.15f + control.wide * dp, r * 1.15f, line) }
        }

        private fun key(c: Canvas, cx: Float, cy: Float, wide: Float) {
            val halfW = r + wide
            if (picture != null && control.drawing.alone) { picture(c, picture, cx, cy, if (on) 0.9f else 1f, if (on) lit else rest); return }
            // The hole in the case.
            fade(cy - r, cy + r, 0xFF05070B.toInt(), 0xFF2B3240.toInt()); round(c, cx, cy, halfW, r, fill)
            val sink = if (on) r * 0.05f else 0f
            val edge = if (on) 0.86f else 0.91f
            if (!on) shadow(c, cx, cy, halfW - r * 0.09f, r * 0.91f)
            // The cap: its side, then its slightly domed top.
            fade(cy - r, cy + r, if (on) 0xFF1A1F2A.toInt() else 0xFF5B6577.toInt(), 0xFF10141C.toInt()); round(c, cx, cy + sink, halfW - r * (1 - edge), r * edge, fill)
            fade(cy - r, cy + r, if (on) 0xFF1C222E.toInt() else 0xFF3A4251.toInt(), if (on) 0xFF2A3140.toInt() else 0xFF1B202B.toInt()); round(c, cx, cy + sink, halfW - r * (1 - edge + 0.07f), r * (edge - 0.07f), fill)
            if (!on) { fade(cy - r * 0.8f, cy - r * 0.05f, 0x3DFFFFFF, 0x00FFFFFF); round(c, cx, cy - r * 0.3f, halfW - r * 0.32f, r * 0.42f, fill) }
            else { line.color = colour; line.alpha = 200; line.strokeWidth = r * 0.06f; round(c, cx, cy + sink, halfW - r * 0.17f, r * 0.83f, line) }
            if (picture != null) picture(c, picture, cx, cy + sink, 1f, rest) else mark(c, cx, cy + sink)
        }

        private fun mark(c: Canvas, cx: Float, cy: Float) {
            line.color = colour; line.alpha = 255; line.strokeCap = Paint.Cap.ROUND
            when {
                control.label.isNotEmpty() && control.kind != Kind.MENU && act != Act.PAD + 6 && act != Act.PAD + 7 && act != Act.LEFT && act != Act.RIGHT -> words(c, cx, cy)
                control.kind == Kind.MENU || act == Act.PAD + 7 -> { line.strokeWidth = r * 0.13f; for (i in -1..1) c.drawLine(cx - r * 0.38f, cy + i * r * 0.3f, cx + r * 0.38f, cy + i * r * 0.3f, line); if (control.kind == Kind.MENU) dot(c, cx, cy) }
                act == Act.PAD + 6 -> { line.strokeWidth = r * 0.12f; val q = r * 0.3f; c.drawRect(cx - q * 1.3f, cy - q * 1.1f, cx + q * 0.6f, cy + q * 0.6f, line); c.drawRect(cx - q * 0.5f, cy - q * 0.4f, cx + q * 1.3f, cy + q * 1.2f, line) }
                act == Act.LEFT || act == Act.RIGHT -> {
                    // A mouse with that button filled.
                    val a = r * 0.34f; val b = r * 0.5f; val side = if (act == Act.LEFT) -1 else 1
                    fill.shader = null; fill.color = colour; head.reset()
                    box.set(cx - a, cy - b, cx + a, cy + b); head.addRoundRect(box, a, a, Path.Direction.CW)
                    c.save(); c.clipRect(if (side < 0) cx - a else cx + r * 0.03f, cy - b, if (side < 0) cx - r * 0.03f else cx + a, cy - r * 0.03f); c.drawPath(head, fill); c.restore()
                    line.strokeWidth = r * 0.06f; c.drawPath(head, line); c.drawLine(cx - a, cy, cx + a, cy, line); c.drawLine(cx, cy - b, cx, cy, line)
                }
            }
        }

        private fun words(c: Canvas, cx: Float, cy: Float) {
            text.textSize = r * if (control.label.length > 1) 0.72f else 1.0f
            // Long words are made to fit.
            val room = (r + control.wide * dp) * 1.62f
            text.measureText(control.label).let { if (it > room) text.textSize *= room / it }
            // Printed: a dark edge below, then the letter.
            val base = cy - (text.ascent() + text.descent()) / 2
            text.color = 0x99000000.toInt(); c.drawText(control.label, cx, base + r * 0.05f, text)
            text.color = colour; c.drawText(control.label, cx, base, text)
        }

        private fun dot(c: Canvas, cx: Float, cy: Float) { line.color = 0xFF22D3EE.toInt(); line.strokeWidth = r * 0.07f; c.drawCircle(cx, cy, r * 0.68f, line) }

        private fun dish(c: Canvas, cx: Float, cy: Float) {
            fade(cy - r, cy + r, 0xFF0A0D13.toInt(), 0xFF39414F.toInt()); c.drawCircle(cx, cy, r, fill)
            glow(cx, cy - r * 0.1f, r * 0.95f, 0xFF242A36.toInt(), 0xFF151A23.toInt(), 0xFF07090E.toInt()); c.drawCircle(cx, cy, r * 0.94f, fill)
        }

        private val arm = Path()
        private val head = Path()

        private fun cross(c: Canvas, cx: Float, cy: Float) {
            glow(cx, cy, r, 0xFF232935.toInt(), 0xFF151A23.toInt(), 0xFF0A0D13.toInt()); c.drawCircle(cx, cy, r, fill)
            val long = r * 0.86f; val half = r * 0.29f; val round = r * 0.1f
            arm.reset()
            box.set(cx - half, cy - long, cx + half, cy + long); arm.addRoundRect(box, round, round, Path.Direction.CW)
            head.reset(); box.set(cx - long, cy - half, cx + long, cy + half); head.addRoundRect(box, round, round, Path.Direction.CW)
            arm.op(head, Path.Op.UNION)
            c.save(); c.translate(0f, r * 0.06f); fill.shader = null; fill.color = 0xAA000000.toInt(); c.drawPath(arm, fill); c.restore()
            // It tips towards the pressed side.
            val dx = (if (cross and 2 != 0) 1 else 0) - (if (cross and 8 != 0) 1 else 0); val dy = (if (cross and 4 != 0) 1 else 0) - (if (cross and 1 != 0) 1 else 0)
            c.save(); c.translate(dx * r * 0.03f, dy * r * 0.03f)
            fill.color = Color.BLACK
            fill.shader = LinearGradient(cx - dx * long, cy - (if (dx == 0 && dy == 0) long else dy * long), cx + dx * long, cy + (if (dx == 0 && dy == 0) long else dy * long), if (cross == 0) 0xFF434C5C.toInt() else 0xFF4A5466.toInt(), 0xFF171C26.toInt(), Shader.TileMode.CLAMP)
            c.drawPath(arm, fill)
            line.color = 0x40FFFFFF; line.strokeWidth = r * 0.025f; c.drawPath(arm, line)
            glow(cx, cy, r * 0.24f, 0xFF141923.toInt(), 0xFF2A313E.toInt()); c.drawCircle(cx, cy, r * 0.2f, fill)
            for ((bit, angle) in listOf(1 to 0f, 2 to 90f, 4 to 180f, 8 to 270f)) {
                c.save(); c.rotate(angle, cx, cy)
                head.reset(); head.moveTo(cx, cy - r * 0.74f); head.lineTo(cx + r * 0.13f, cy - r * 0.55f); head.lineTo(cx - r * 0.13f, cy - r * 0.55f); head.close()
                fill.shader = null; fill.color = if (cross and bit != 0) 0xFF22D3EE.toInt() else 0x8CE6ECF5.toInt(); c.drawPath(head, fill)
                c.restore()
            }
            c.restore()
        }
    }

    /** The part of a stick the thumb lies on. */
    private class Cap(context: Context, control: Control, dp: Float, private val picture: Bitmap?, tint: Int) : Piece(context, control, dp) {
        private val colours = if (control.drawing.tint) PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN) else null

        override fun onDraw(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val a = r * Control.CAP
            if (picture != null) { picture(c, picture, cx, cy, Control.CAP, colours); return }
            glow(cx, cy + r * 0.12f, a * 1.3f, 0xB0000000.toInt(), 0x70000000, 0x00000000); c.drawCircle(cx, cy + r * 0.12f, a * 1.3f, fill)
            fade(cy - a, cy + a, 0xFF5A6476.toInt(), 0xFF12161F.toInt()); c.drawCircle(cx, cy, a, fill)
            // Grooves for grip around the rim.
            line.color = 0x66000000; line.strokeWidth = r * 0.02f
            for (i in 0 until 40) { c.save(); c.rotate(i * 9f, cx, cy); c.drawLine(cx, cy - a * 0.98f, cx, cy - a * 0.84f, line); c.restore() }
            // The hollow top.
            fade(cy - a * 0.8f, cy + a * 0.8f, 0xFF151A23.toInt(), 0xFF3C4555.toInt()); c.drawCircle(cx, cy, a * 0.8f, fill)
            glow(cx, cy + a * 0.18f, a * 0.86f, 0xFF333B4A.toInt(), 0xFF262C38.toInt(), 0xFF1B202A.toInt()); c.drawCircle(cx, cy, a * 0.75f, fill)
        }
    }
}
