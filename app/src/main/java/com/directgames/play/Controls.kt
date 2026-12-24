package com.directgames.play

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What on-screen buttons do, without drawing them. All lengths are in dp. */
enum class Kind { BUTTON, TRIGGER, CROSS, STICK, MENU }

/** Scan codes stay below this; mouse buttons are this and 1 (left), 2 (right) or 4 (middle). */
const val MOUSE = 0x1000
/** The four keys a stick presses: up, right, down, left. */
val WALK = intArrayOf(0x11, 0x20, 0x1f, 0x1e)

/** One control: round, or longer by [wide] to both sides. [bit]: its button, trigger (0/1) or stick (0/1). */
data class Control(val id: String, val kind: Kind, val bit: Int, val x: Float, val y: Float, val r: Float, val wide: Float = 0f, /** The key or mouse button it stands for. */ val key: Int = 0) {
    /** How far a finger is from the middle: 1 = at the edge. */
    fun away(px: Float, py: Float) = hypot(max(abs(px - x) - wide, 0f), py - y) / r
    val face get() = kind == Kind.BUTTON && bit < 4 && key == 0
    val mouse get() = key and MOUSE != 0
}

/** The places of a real pad: stick and buttons where the thumbs rest, the others below them, shoulders on top. */
fun controls(w: Float, h: Float, size: Float, moved: Map<String, Pair<Float, Float>> = emptyMap()): List<Control> {
    val s = size * min(h / 440f, 1.15f)
    fun right(x: Float) = w - x * s
    fun left(x: Float) = x * s
    fun low(y: Float) = h - y * s
    val d = 47f
    val all = listOf(
        Control("L2", Kind.TRIGGER, 0, left(66f), 36f * s, 23f * s, 26f * s), Control("R2", Kind.TRIGGER, 1, right(66f), 36f * s, 23f * s, 26f * s),
        Control("L1", Kind.BUTTON, 4, left(66f), 90f * s, 20f * s, 28f * s), Control("R1", Kind.BUTTON, 5, right(66f), 90f * s, 20f * s, 28f * s),
        Control("LS", Kind.STICK, 0, left(98f), low(190f), 60f * s), Control("RS", Kind.STICK, 1, right(222f), low(78f), 54f * s),
        Control("cross", Kind.CROSS, 0, left(222f), low(78f), 58f * s),
        Control("Y", Kind.BUTTON, 3, right(98f), low(190f + d), 28f * s), Control("A", Kind.BUTTON, 0, right(98f), low(190f - d), 28f * s),
        Control("X", Kind.BUTTON, 2, right(98f + d), low(190f), 28f * s), Control("B", Kind.BUTTON, 1, right(98f - d), low(190f), 28f * s),
        Control("L3", Kind.BUTTON, 8, left(226f), low(164f), 17f * s), Control("R3", Kind.BUTTON, 9, right(226f), low(164f), 17f * s),
        Control("SELECT", Kind.BUTTON, 6, w / 2 - 62f * s, low(26f), 13f * s, 13f * s), Control("START", Kind.BUTTON, 7, w / 2 + 62f * s, low(26f), 13f * s, 13f * s),
        Control("menu", Kind.MENU, 0, w / 2, low(28f), 18f * s),
    )
    return all.placed(w, h, moved)
}

private fun List<Control>.placed(w: Float, h: Float, moved: Map<String, Pair<Float, Float>>) = map { c -> moved[c.id]?.let { (dx, dy) -> c.copy(x = (c.x + dx).coerceIn(c.r, w - c.r), y = (c.y + dy).coerceIn(c.r, h - c.r)) } ?: c }

/** Keyboard and mouse: walking on the left, shooting on the right; everywhere else a finger turns the view. */
fun keyControls(w: Float, h: Float, size: Float, moved: Map<String, Pair<Float, Float>> = emptyMap()): List<Control> {
    val s = size * min(h / 440f, 1.15f)
    fun key(id: String, code: Int, x: Float, y: Float, r: Float = 23f, wide: Float = 0f) = Control(id, Kind.BUTTON, 31, if (x < 0) w + x * s else x * s, if (y < 0) h + y * s else y * s, r * s, wide * s, code)
    return listOf(
        key("Esc", 0x01, 46f, 34f, 17f, 10f), key("Tab", 0x0f, 112f, 34f, 17f, 10f), key("I", 0x17, 170f, 34f, 17f), key("M", 0x32, 214f, 34f, 17f),
        key("1", 0x02, -178f, 34f, 17f), key("2", 0x03, -134f, 34f, 17f), key("3", 0x04, -90f, 34f, 17f), key("4", 0x05, -46f, 34f, 17f),
        Control("WASD", Kind.STICK, 0, 98f * s, h - 176f * s, 60f * s, key = 1),
        key("Shift", 0x2a, 56f, -290f, 20f, 18f), key("Ctrl", 0x1d, 200f, -62f, 20f, 16f), key("C", 0x2e, 262f, -62f, 20f),
        key("left", MOUSE or 1, -84f, -122f, 38f), key("right", MOUSE or 2, -176f, -86f, 30f), key("Space", 0x39, -270f, -48f, 21f, 30f),
        key("R", 0x13, -70f, -226f), key("E", 0x12, -134f, -200f), key("F", 0x21, -190f, -162f), key("Q", 0x10, -70f, -288f), key("G", 0x22, -254f, -110f, 20f),
        Control("menu", Kind.MENU, 0, w / 2, h - 28f * s, 18f * s),
    ).placed(w, h, moved)
}

class PadState {
    var buttons = 0
    /** 1 up, 2 right, 4 down, 8 left. */
    var cross = 0
    /** Keys and mouse buttons that are down. */
    var keys = emptySet<Int>()
    /** Left stick, right stick, triggers. */
    val axes = FloatArray(6)
}

/**
 * Fingers on the controls. A finger that began on a button may slide to others: it presses what is
 * under it. A stick comes to the finger that touches its surroundings and goes home when it leaves.
 */
class Fingers(var controls: List<Control>, private val changed: (PadState) -> Unit, private val pressed: () -> Unit = {}, private val menu: () -> Unit = {}, private val look: (Float, Float) -> Unit = { _, _ -> }) {
    private class Stick(val control: Control, val x: Float, val y: Float)

    val state = PadState()
    private val sliding = LinkedHashMap<Int, List<Control>>()
    /** Fingers on a mouse button turn the view while they hold it. */
    private val aiming = HashMap<Int, Pair<Float, Float>>()
    private val sticks = LinkedHashMap<Int, Stick>()

    /** What is pressed now, by name. */
    val down get() = sliding.values.flatten().map { it.id }.toSet()

    /** Where a stick's middle is while a finger holds it. */
    fun middle(id: String): Pair<Float, Float>? = sticks.values.firstOrNull { it.control.id == id }?.let { it.x to it.y }

    private fun under(x: Float, y: Float): List<Control> {
        val near = controls.filter { it.kind != Kind.STICK && it.away(x, y) <= REACH }.sortedBy { it.away(x, y) }
        // Between two of A, B, X and Y a thumb presses both, as on a real pad.
        return if (near.size > 1 && near[0].face && near[1].face) near.take(2) else near.take(1)
    }

    /** False: this finger is none of ours. */
    fun down(id: Int, x: Float, y: Float): Boolean {
        val on = under(x, y)
        if (on.isNotEmpty()) { sliding[id] = on; if (on[0].mouse) aiming[id] = x to y; pressed(); tell(id, x, y); return true }
        val stick = controls.filter { c -> c.kind == Kind.STICK && sticks.values.none { it.control.id == c.id } }.minByOrNull { it.away(x, y) } ?: return false
        if (stick.away(x, y) > AROUND) return false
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
            if (now.any { n -> before.none { it.id == n.id } }) pressed()
        } else if (id !in sticks) return
        tell(id, x, y)
    }

    fun up(id: Int) {
        val on = sliding.remove(id)
        val stick = sticks.remove(id)
        if (on == null && stick == null) return
        stick?.control?.let { state.axes[it.bit * 2] = 0f; state.axes[it.bit * 2 + 1] = 0f }
        crosses.remove(id); aiming.remove(id)
        tell(-1, 0f, 0f)
        if (on?.any { it.kind == Kind.MENU } == true) menu()
    }

    fun release() { sliding.clear(); sticks.clear(); crosses.clear(); aiming.clear(); state.axes.fill(0f); tell(-1, 0f, 0f) }

    private val crosses = HashMap<Int, Int>()

    private fun tell(id: Int, x: Float, y: Float) {
        sticks[id]?.let { s ->
            val reach = s.control.r * TRAVEL
            val dx = (x - s.x) / reach; val dy = (y - s.y) / reach
            val far = max(1f, hypot(dx, dy))
            state.axes[s.control.bit * 2] = dx / far
            state.axes[s.control.bit * 2 + 1] = dy / far
        }
        if (id >= 0) {
            val c = sliding[id]?.firstOrNull { it.kind == Kind.CROSS }
            if (c == null) crosses.remove(id) else crosses[id] = directions(x - c.x, y - c.y, c.r)
        }
        val on = sliding.values.flatten()
        state.buttons = on.filter { it.kind == Kind.BUTTON }.fold(0) { a, c -> a or (1 shl c.bit) }
        state.cross = crosses.values.fold(0) { a, c -> a or c }
        for (t in 0..1) state.axes[4 + t] = if (on.any { it.kind == Kind.TRIGGER && it.bit == t }) 1f else 0f
        val walk = controls.firstOrNull { it.kind == Kind.STICK && it.key != 0 }?.let { directions(state.axes[0], state.axes[1], 1.5f) } ?: 0
        state.keys = on.mapNotNull { c -> c.key.takeIf { it != 0 } }.toSet() + WALK.filterIndexed { i, _ -> walk and (1 shl i) != 0 }
        changed(state)
    }

    companion object {
        /** A thumb is wider than a button looks. */
        private const val REACH = 1.22f
        /** How far around a stick it can be caught. */
        const val AROUND = 2.1f
        /** A stick is fully tilted at this part of its size. */
        const val TRAVEL = 0.62f

        /** Eight directions, nothing in the very middle. */
        fun directions(dx: Float, dy: Float, r: Float): Int {
            if (hypot(dx, dy) < r * 0.2f) return 0
            val eighth = Math.floorMod((atan2(dy, dx) / (Math.PI / 4)).roundToInt(), 8)
            return intArrayOf(2, 2 or 4, 4, 4 or 8, 8, 8 or 1, 1, 1 or 2)[eighth]
        }
    }
}
