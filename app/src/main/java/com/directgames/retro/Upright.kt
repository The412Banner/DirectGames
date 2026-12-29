package com.directgames.retro

import com.directgames.play.Act
import com.directgames.play.Control
import com.directgames.play.Kind
import com.directgames.play.Layout
import com.directgames.play.menu
import com.directgames.retro.Consoles.A
import com.directgames.retro.Consoles.B
import com.directgames.retro.Consoles.L
import com.directgames.retro.Consoles.L2
import com.directgames.retro.Consoles.L3
import com.directgames.retro.Consoles.R
import com.directgames.retro.Consoles.R2
import com.directgames.retro.Consoles.R3
import com.directgames.retro.Consoles.X
import com.directgames.retro.Consoles.Y
import kotlin.math.min

/**
 * The buttons below the picture when the phone is held upright: only those the console's own controller has, under
 * the names they have there. All by libretro's numbers.
 */
class Kit(
    /** One, two, three in a row, four around a middle, or two rows of three (the upper one first). */ val faces: List<Pair<Int, String>>,
    val left: List<Pair<Int, String>> = emptyList(), val right: List<Pair<Int, String>> = emptyList(),
    /** The stick lies where the thumb rests, the cross below it. */ val stickFirst: Boolean = false, val stick: Boolean = false, val second: Boolean = false,
    /** A second cross, up, right, down, left. */ val cross: List<Int> = emptyList(), val select: Boolean = true,
) {
    private val low get() = stick || second || cross.isNotEmpty()

    /** How high they are for a screen [w] dp wide. */
    fun room(w: Float, size: Float) = needs * scale(w, size)
    private val needs get() = (if (low) 254f else 142f) + 76f + if (left.isEmpty() && right.isEmpty()) 6f else 50f
    private fun scale(w: Float, size: Float) = min(w / 400f, 1.25f) * size

    /** On a screen of [w] x [h] dp whose picture ends at [top]. */
    fun controls(console: String, w: Float, h: Float, size: Float, top: Float): List<Control> {
        val s = min(scale(w, size), ((h - top) / needs).coerceAtLeast(0.4f))
        val map = RetroPad.map(console)
        // What the user has put on another button is pressed there.
        fun act(t: Int): Int { val i = map.indexOf(t).takeIf { it >= 0 } ?: RetroPad.OURS.indices.firstOrNull { RetroPad.usual(console, it) == t } ?: 0; return if (i < 10) Act.PAD + i else if (i < 12) Act.TRIGGER + i - 10 else Act.CROSS + i - 12 }
        fun b(t: Int, n: String, x: Float, y: Float, r: Float, wide: Float = 0f) = Control("$t", Kind.BUTTON, listOf(act(t)), x, y, r * s, wide * s, n)
        // Room that is left lifts them off the lower edge.
        val lift = (((h - top) / s - needs) * 0.5f).coerceIn(0f, 80f)
        fun low(y: Float) = h - y * s
        val main = low((if (low) 254f else 142f) + lift); val under = low(134f + lift * 0.7f)
        val out = ArrayList<Control>()
        fun cross(x: Float, y: Float, r: Float) = Control("cross", Kind.CROSS, Act.four(Act.CROSS), x, y, r * s)
        fun stick(id: String, from: Int, x: Float, y: Float, r: Float) = Control(id, Kind.STICK, Act.four(from), x, y, r * s, around = 1.3f)
        val inner = 118f * s
        if (stickFirst) { out += stick("LS", Act.STICK_L, 86f * s, main, 56f); out += cross(inner, under, 46f) }
        else { out += cross(84f * s, main, 62f); if (stick) out += stick("LS", Act.STICK_L, inner, under, 46f) }
        if (second) out += stick("RS", Act.STICK_R, w - inner, under, 46f)
        if (cross.isNotEmpty()) out += Control("cross2", Kind.CROSS, cross.map(::act), w - inner, under, 46f * s)

        fun face(i: Int, dx: Float, dy: Float, r: Float, x: Float = 90f) { val (t, n) = faces[i]; out += b(t, n, w - (x - dx) * s, main + dy * s, r) }
        when (faces.size) {
            1 -> face(0, 0f, 0f, 42f)
            2 -> { face(0, -36f, 20f, 33f); face(1, 35f, -20f, 33f) }
            3 -> for (i in 0..2) face(i, (i - 1) * 60f, (1 - i) * 16f, 28f, 98f)
            4 -> { val d = 46f; face(0, 0f, d, 28f); face(1, d, 0f, 28f); face(2, -d, 0f, 28f); face(3, 0f, -d, 28f) }
            else -> for (i in 0..5) face(i, (i % 3 - 1) * 56f, (if (i < 3) -31f else 29f) + (1 - i % 3) * 8f, 25f, 96f)
        }
        val high = main - 101f * s
        for ((i, p) in left.withIndex()) out += b(p.first, p.second, (48f + i * 80f) * s, high, 18f, 18f)
        for ((i, p) in right.withIndex()) out += b(p.first, p.second, w - (48f + i * 80f) * s, high, 18f, 18f)
        if (select) out += b(Consoles.SELECT, "Select", w / 2 - 68f * s, low(34f), 14f, 14f)
        out += b(Consoles.START, "Start", w / 2 + 68f * s, low(34f), 14f, 14f)
        return out + menu(w, h, s).copy(y = low(34f))
    }
}

/** Old consoles with the phone held upright. */
object Upright {
    private fun two(l: String = "B", r: String = "A") = listOf(B to l, A to r)
    private fun four(down: String, right: String, left: String, up: String) = listOf(B to down, A to right, Y to left, X to up)
    private val L_ = listOf(L to "L"); private val R_ = listOf(R to "R")
    private val nintendo = four("B", "A", "Y", "X")
    private val sony = four("✕", "○", "□", "△")
    private val sega = listOf(L to "X", X to "Y", R to "Z", Y to "A", B to "B", A to "C")

    private val all = mapOf(
        "nes" to Kit(two()), "fds" to Kit(two()), "gb" to Kit(two()), "gbc" to Kit(two()), "gba" to Kit(two(), L_, R_),
        "snes" to Kit(nintendo, L_, R_), "nds" to Kit(nintendo, L_, R_),
        "virtualboy" to Kit(two(), L_, R_, cross = listOf(L2, R3, L3, R2)),
        "n64" to Kit(listOf(Y to "B", B to "A"), listOf(L to "L", L2 to "Z"), R_, stickFirst = true, stick = true, second = true, select = false),
        "gamecube" to Kit(listOf(A to "A", X to "X", B to "B", Y to "Y"), listOf(L2 to "L"), listOf(R2 to "R", R to "Z"), stickFirst = true, stick = true, second = true, select = false),
        "wii" to Kit(listOf(A to "A", B to "B", X to "X", Y to "Y"), listOf(L to "L", L2 to "L2"), listOf(R to "R", R2 to "R2"), stick = true, second = true),
        "psx" to Kit(sony, listOf(L to "L1", L2 to "L2"), listOf(R to "R1", R2 to "R2"), stick = true, second = true),
        "ps2" to Kit(sony, listOf(L to "L1", L2 to "L2"), listOf(R to "R1", R2 to "R2"), stick = true, second = true),
        "psp" to Kit(sony, L_, R_, stick = true),
        "dreamcast" to Kit(four("A", "B", "X", "Y"), listOf(L2 to "L"), listOf(R2 to "R"), stickFirst = true, stick = true, select = false),
        "saturn" to Kit(listOf(Y to "X", X to "Y", L to "Z", B to "A", A to "B", R to "C"), listOf(L2 to "L"), listOf(R2 to "R"), stick = true, select = false),
        "genesis" to Kit(sega), "segacd" to Kit(sega), "sega32x" to Kit(sega),
        "mastersystem" to Kit(two("1", "2"), select = false), "gamegear" to Kit(two("1", "2"), select = false), "sg1000" to Kit(two("1", "2"), select = false),
        "arcade" to Kit(four("A", "B", "C", "D"), L_, R_), "neogeo" to Kit(four("A", "B", "C", "D")), "ngpc" to Kit(two("A", "B"), select = false),
        "pcengine" to Kit(two("II", "I")), "pcenginecd" to Kit(two("II", "I")),
        "atari2600" to Kit(listOf(B to "Fire")), "atari7800" to Kit(two("1", "2")),
        "lynx" to Kit(two(), listOf(L to "1"), listOf(R to "2"), select = false),
        "jaguar" to Kit(listOf(Y to "C", B to "B", A to "A")), "3do" to Kit(listOf(Y to "A", B to "B", A to "C"), L_, R_),
        "colecovision" to Kit(four("L", "R", "1", "2"), listOf(L to "3"), listOf(R to "4")),
        "wonderswan" to Kit(two(), cross = listOf(R2, R, L2, L)),
    )
    /** For a console that is not named here: everything. */
    private val whole = Kit(nintendo, listOf(L to "L", L2 to "L2"), listOf(R to "R", R2 to "R2"), stick = true, second = true)

    /** The other engine of the Saturn has two buttons the other way round. */
    private val yaba = Kit(listOf(Y to "X", X to "Y", R to "Z", B to "A", A to "B", L to "C"), listOf(L2 to "L"), listOf(R2 to "R"), stick = true, select = false)

    fun of(console: String, core: String = ""): Kit = if (core == "yabasanshiro") yaba else all[console] ?: whole

    /** As a layout like any other; [top]: where the picture ends, in dp. */
    fun layout(console: String, core: String, top: () -> Float) = Layout(Layout.PAD, "Controller", emptyList(), built = { w, h, size -> of(console, core).controls(console, w, h, size, top()) })
}
