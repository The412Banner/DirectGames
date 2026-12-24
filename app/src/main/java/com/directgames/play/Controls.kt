package com.directgames.play

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What on-screen buttons do, without drawing them. All lengths are in dp. */
enum class Kind { BUTTON, CROSS, STICK, MENU }

/** What a control does, as a number: a key's scan code (0x100 = "extended"), or one of these. */
object Act {
    const val MOUSE = 0x1000
    const val LEFT = MOUSE or 1; const val RIGHT = MOUSE or 2; const val MIDDLE = MOUSE or 4
    const val WHEEL_UP = MOUSE or 0x10; const val WHEEL_DOWN = MOUSE or 0x20
    /** Moves the pointer; + 0 up, 1 right, 2 down, 3 left, like all fours below. */
    const val MOVE = MOUSE or 0x100
    /** + the controller's button: A B X Y L1 R1 Select Start L3 R3. */
    const val PAD = 0x2000
    const val TRIGGER = PAD or 0x10
    const val STICK_L = PAD or 0x20
    const val STICK_R = PAD or 0x30
    const val CROSS = PAD or 0x40
    /** The phone's own keyboard. */
    const val TYPE = 0x4000

    fun four(from: Int) = List(4) { from + it }
    val WASD = listOf(0x11, 0x20, 0x1f, 0x1e)
    val ARROWS = listOf(0x148, 0x14d, 0x150, 0x14b)
    fun isPad(a: Int) = a and PAD != 0
    /** Mouse buttons that are held; while a finger holds one it also aims. */
    fun aims(a: Int) = a == LEFT || a == RIGHT || a == MIDDLE
}

/**
 * One control: round, or longer by [wide] to both sides; [corner] 1 = its ends are half circles.
 * [acts]: what a button presses, all at once; of a cross or stick up, right, down, left.
 */
data class Control(
    val id: String, val kind: Kind, val acts: List<Int>, val x: Float, val y: Float, val r: Float, val wide: Float = 0f,
    val label: String = id, val corner: Float = 1f, /** One tap presses, the next lets go. */ val stays: Boolean = false, /** How far around a stick it can be caught. */ val around: Float = 2.1f, val drawing: Drawing = Drawing(),
) {
    /** How far a finger is from the middle: 1 = at the edge. */
    fun away(px: Float, py: Float) = hypot(max(abs(px - x) - wide, 0f), py - y) / r
    val face get() = kind == Kind.BUTTON && acts.size == 1 && acts[0] in Act.PAD..Act.PAD + 3
    /** Only a picture: shared layouts lay such ones over their cross. */
    val idle get() = kind == Kind.BUTTON && acts.isEmpty()
    /** Of its letters and signs, as printed on a real pad. */
    val colour get() = when (acts.singleOrNull()) { Act.PAD -> 0xFF6BD36B; Act.PAD + 1 -> 0xFFFF6464; Act.PAD + 2 -> 0xFF5AA9FF; Act.PAD + 3 -> 0xFFFFD04D; else -> 0xFFE6ECF5 }.toInt()

    /** Half the width and height of a [w] x [h] picture on it: instead of the button, or inside its shape. The room for it is Bannerlator's. */
    fun fit(w: Int, h: Int): Pair<Float, Float> {
        val part = when { kind == Kind.STICK -> 1f; drawing.alone -> if (wide > 0) 0.75f else if (corner < 1) 0.8f else 0.833f; else -> if (wide > 0) 0.75f else if (corner < 1) 0.6f else 0.667f }
        val k = min((r * part + if (drawing.alone) wide else 0f) / w, r * part / h)
        return k * w to k * h
    }
    companion object { /** A stick's cap against its dish. */ const val CAP = 0.62f }
}

/** The pictures of a control by their numbers: 0 = none, up to 39 the built-in ones, from 100 on the layout's own. [picture] is a button's or a stick's dish, [knob] its cap. */
data class Drawing(val picture: Int = 0, val knob: Int = 0, /** In the control's colour instead of its own ones. */ val tint: Boolean = false, /** Without the button's shape around it. */ val bare: Boolean = true) {
    val alone get() = picture >= 100 && bare
    val tinted get() = tint || picture in 1..BUILT
    companion object { const val BUILT = 39 }
}

/** The places of a real pad: stick and buttons where the thumbs rest, the others below them, shoulders on top. */
fun controls(w: Float, h: Float, size: Float): List<Control> {
    val s = size * min(h / 440f, 1.15f)
    fun right(x: Float) = w - x * s
    fun left(x: Float) = x * s
    fun low(y: Float) = h - y * s
    fun b(id: String, bit: Int, x: Float, y: Float, r: Float, wide: Float = 0f) = Control(id, Kind.BUTTON, listOf(Act.PAD or bit), x, y, r * s, wide * s)
    val d = 47f
    return listOf(
        b("L2", 0x10, left(66f), 36f * s, 23f, 26f), b("R2", 0x11, right(66f), 36f * s, 23f, 26f), b("L1", 4, left(66f), 90f * s, 20f, 28f), b("R1", 5, right(66f), 90f * s, 20f, 28f),
        Control("LS", Kind.STICK, Act.four(Act.STICK_L), left(98f), low(190f), 60f * s), Control("RS", Kind.STICK, Act.four(Act.STICK_R), right(222f), low(78f), 54f * s),
        Control("cross", Kind.CROSS, Act.four(Act.CROSS), left(222f), low(78f), 58f * s),
        b("Y", 3, right(98f), low(190f + d), 28f), b("A", 0, right(98f), low(190f - d), 28f), b("X", 2, right(98f + d), low(190f), 28f), b("B", 1, right(98f - d), low(190f), 28f),
        b("L3", 8, left(226f), low(164f), 17f), b("R3", 9, right(226f), low(164f), 17f), b("SELECT", 6, w / 2 - 62f * s, low(26f), 13f, 13f), b("START", 7, w / 2 + 62f * s, low(26f), 13f, 13f), menu(w, h, s),
    )
}

/** The way into the app's own menu; every layout has it. */
fun menu(w: Float, h: Float, s: Float) = Control("menu", Kind.MENU, emptyList(), w / 2, h - 28f * s, 18f * s)

/** Keyboard and mouse: walking on the left, shooting on the right; everywhere else a finger turns the view. */
fun keyControls(w: Float, h: Float, size: Float): List<Control> {
    val s = size * min(h / 440f, 1.15f)
    fun key(id: String, act: Int, x: Float, y: Float, r: Float = 23f, wide: Float = 0f) = Control(id, Kind.BUTTON, listOf(act), if (x < 0) w + x * s else x * s, if (y < 0) h + y * s else y * s, r * s, wide * s)
    return listOf(
        key("Esc", 0x01, 46f, 34f, 17f, 10f), key("Tab", 0x0f, 112f, 34f, 17f, 10f), key("I", 0x17, 170f, 34f, 17f), key("M", 0x32, 214f, 34f, 17f),
        key("1", 0x02, -178f, 34f, 17f), key("2", 0x03, -134f, 34f, 17f), key("3", 0x04, -90f, 34f, 17f), key("4", 0x05, -46f, 34f, 17f),
        Control("WASD", Kind.STICK, Act.WASD, 98f * s, h - 176f * s, 60f * s),
        key("Shift", 0x2a, 56f, -290f, 20f, 18f), key("Ctrl", 0x1d, 200f, -62f, 20f, 16f), key("C", 0x2e, 262f, -62f, 20f),
        key("left", Act.LEFT, -84f, -122f, 38f), key("right", Act.RIGHT, -176f, -86f, 30f), key("Space", 0x39, -270f, -48f, 21f, 30f),
        key("R", 0x13, -70f, -226f), key("E", 0x12, -134f, -200f), key("F", 0x21, -190f, -162f), key("Q", 0x10, -70f, -288f), key("G", 0x22, -254f, -110f, 20f), menu(w, h, s),
    )
}

/** Everything that is pressed at the moment. */
class PadState {
    var buttons = 0
    /** 1 up, 2 right, 4 down, 8 left. */
    var cross = 0
    /** Left stick, right stick, triggers. */
    val axes = FloatArray(6)
    /** Keys and mouse buttons that are down. */
    var keys = emptySet<Int>()
    /** Which way a stick pushes the pointer. */
    var pushX = 0f
    var pushY = 0f
}

/**
 * Fingers on the controls. A finger that began on a button may slide to others: it presses what is
 * under it. A stick comes to the finger that touches its surroundings and goes home when it leaves.
 */
class Fingers(controls: List<Control>, private val changed: (PadState) -> Unit, private val pressed: () -> Unit = {}, private val menu: () -> Unit = {}, private val look: (Float, Float) -> Unit = { _, _ -> }) {
    private class Stick(val control: Control, val x: Float, val y: Float, var dx: Float = 0f, var dy: Float = 0f)

    var controls = controls
        set(v) { release(); field = v }
    val state = PadState()
    private val sliding = LinkedHashMap<Int, List<Control>>()
    /** Fingers on a mouse button turn the view while they hold it. */
    private val aiming = HashMap<Int, Pair<Float, Float>>()
    private val sticks = LinkedHashMap<Int, Stick>()
    private val crosses = HashMap<Int, Pair<Control, Int>>()
    /** Controls that stay pressed until the next tap. */
    private val staying = LinkedHashSet<String>()

    /** What is pressed now, by name. */
    val down get() = sliding.values.flatten().filter { !it.stays }.map { it.id }.toSet() + staying

    /** Where a stick's middle is while a finger holds it, and how far it is pushed. */
    fun middle(id: String): Pair<Float, Float>? = sticks.values.firstOrNull { it.control.id == id }?.let { it.x to it.y }
    fun push(id: String): Pair<Float, Float> = sticks.values.firstOrNull { it.control.id == id }?.let { it.dx to it.dy } ?: (0f to 0f)
    fun cross(id: String) = crosses.values.filter { it.first.id == id }.fold(0) { a, c -> a or c.second }

    private fun under(x: Float, y: Float): List<Control> {
        val near = controls.filter { it.kind != Kind.STICK && !it.idle && it.away(x, y) <= REACH }.sortedBy { it.away(x, y) }
        // Between two of A, B, X and Y a thumb presses both, as on a real pad.
        return if (near.size > 1 && near[0].face && near[1].face) near.take(2) else near.take(1)
    }

    private fun toggle(now: List<Control>) { for (c in now.filter { it.stays }) if (!staying.remove(c.id)) staying += c.id }

    /** False: this finger is none of ours. */
    fun down(id: Int, x: Float, y: Float): Boolean {
        val on = under(x, y)
        if (on.isNotEmpty()) { sliding[id] = on; toggle(on); if (on[0].acts.any(Act::aims)) aiming[id] = x to y; pressed(); tell(id, x, y); return true }
        val stick = controls.filter { c -> c.kind == Kind.STICK && sticks.values.none { it.control.id == c.id } && c.away(x, y) <= c.around }.minByOrNull { it.away(x, y) } ?: return false
        sticks[id] = Stick(stick, x, y)
        tell(id, x, y)
        return true
    }

    fun move(id: Int, x: Float, y: Float) {
        aiming[id]?.let { (fx, fy) -> aiming[id] = x to y; look(x - fx, y - fy); return }
        val before = sliding[id]
        if (before != null) {
            val on = under(x, y)
            // The menu opens only when a finger was put on it.
            val now = if (before.any { it.kind == Kind.MENU }) on.filter { it.kind == Kind.MENU } else on.filter { it.kind != Kind.MENU }
            sliding[id] = now
            val new = now.filter { n -> before.none { it.id == n.id } }
            if (new.isNotEmpty()) { toggle(new); pressed() }
        } else if (id !in sticks) return
        tell(id, x, y)
    }

    fun up(id: Int) {
        val on = sliding.remove(id)
        val stick = sticks.remove(id)
        if (on == null && stick == null) return
        crosses.remove(id); aiming.remove(id)
        tell(-1, 0f, 0f)
        if (on?.any { it.kind == Kind.MENU } == true) menu()
    }

    fun release() { sliding.clear(); sticks.clear(); crosses.clear(); aiming.clear(); staying.clear(); tell(-1, 0f, 0f) }

    private fun tell(id: Int, x: Float, y: Float) {
        sticks[id]?.let { s ->
            val reach = s.control.r * TRAVEL
            val dx = (x - s.x) / reach; val dy = (y - s.y) / reach
            val far = max(1f, hypot(dx, dy))
            s.dx = dx / far; s.dy = dy / far
        }
        if (id >= 0) {
            val c = sliding[id]?.firstOrNull { it.kind == Kind.CROSS }
            if (c == null) crosses.remove(id) else crosses[id] = c to directions(x - c.x, y - c.y, c.r)
        }
        val acts = LinkedHashSet<Int>()
        for (c in sliding.values.flatten()) if (c.kind == Kind.BUTTON && !c.stays) acts += c.acts
        for (c in controls) if (c.id in staying) acts += c.acts
        for ((c, to) in crosses.values) acts += c.acts.filterIndexed { i, _ -> to and (1 shl i) != 0 }
        state.axes.fill(0f); state.pushX = 0f; state.pushY = 0f
        for (s in sticks.values) {
            // Four directions of one stick stay smooth; anything else is pressed or not.
            when (s.control.acts) {
                LEFT_STICK -> { state.axes[0] = s.dx; state.axes[1] = s.dy }
                RIGHT_STICK -> { state.axes[2] = s.dx; state.axes[3] = s.dy }
                POINTER -> { state.pushX = s.dx; state.pushY = s.dy }
                else -> directions(s.dx, s.dy, 1.5f).let { to -> acts += s.control.acts.filterIndexed { i, _ -> to and (1 shl i) != 0 } }
            }
        }
        state.buttons = 0; state.cross = 0
        for (a in acts) when {
            !Act.isPad(a) -> {}
            a >= Act.CROSS -> state.cross = state.cross or (1 shl (a and 3))
            a >= Act.STICK_L -> { val at = (if (a >= Act.STICK_R) 2 else 0) + if (a and 1 == 0) 1 else 0; state.axes[at] = if (a and 3 == 0 || a and 3 == 3) -1f else 1f }
            a >= Act.TRIGGER -> state.axes[4 + (a and 1)] = 1f
            else -> state.buttons = state.buttons or (1 shl (a and 0xf))
        }
        for (a in acts) if (a in Act.MOVE..Act.MOVE + 3) when (a and 3) { 0 -> state.pushY = -1f; 1 -> state.pushX = 1f; 2 -> state.pushY = 1f; else -> state.pushX = -1f }
        state.keys = acts.filter { !Act.isPad(it) && it !in Act.MOVE..Act.MOVE + 3 }.toSet()
        changed(state)
    }

    companion object {
        /** A thumb is wider than a button looks. */
        private const val REACH = 1.22f
        /** A stick is fully tilted at this part of its size. */
        const val TRAVEL = 0.62f
        private val LEFT_STICK = Act.four(Act.STICK_L)
        private val RIGHT_STICK = Act.four(Act.STICK_R)
        private val POINTER = Act.four(Act.MOVE)

        /** Eight directions, nothing in the very middle. */
        fun directions(dx: Float, dy: Float, r: Float): Int {
            if (hypot(dx, dy) < r * 0.2f) return 0
            val eighth = Math.floorMod((atan2(dy, dx) / (Math.PI / 4)).roundToInt(), 8)
            return intArrayOf(2, 2 or 4, 4, 4 or 8, 8, 8 or 1, 1, 1 or 2)[eighth]
        }
    }
}
