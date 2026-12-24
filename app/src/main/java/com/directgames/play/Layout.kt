package com.directgames.play

import android.view.KeyEvent
import com.directgames.core.Components
import com.directgames.core.Paths
import com.directgames.core.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One control of a layout. Places are parts of the screen and sizes count in hundredths of its
 * width, as in Winlator's files.
 */
data class Item(
    val kind: Kind, val acts: List<Int>, val x: Float, val y: Float, val scale: Float = 1f, val shape: Shape = Shape.ROUND, val label: String = "",
    val stays: Boolean = false, val picture: String? = null, /** A stick that is caught in an area this large. */ val area: Float? = null, val radius: Float? = null,
) {
    enum class Shape(val title: String, val file: String, val halfW: Float, val halfH: Float, val corner: Float) {
        ROUND("Round", "CIRCLE", 3f, 3f, 1f), LONG("Long", "ROUND_RECT", 4f, 2f, 1f), BAR("Bar", "RECT", 4f, 2f, 0.35f), SQUARE("Square", "SQUARE", 2.5f, 2.5f, 0.35f)
    }
    val name get() = label.ifEmpty { if (kind == Kind.BUTTON) Names.short(acts) else "" }
}

/** A set of on-screen controls. The user's are Winlator's .icp files, so other apps can read them, too. */
class Layout(val id: String, val name: String, val items: List<Item>, val pictures: Map<String, String> = emptyMap(), private val built: ((Float, Float, Float) -> List<Control>)? = null) {
    val own get() = built == null

    /** Everything on a screen of [w] x [h] dp. */
    fun controls(w: Float, h: Float, size: Float): List<Control> {
        built?.let { return it(w, h, size) }
        val u = w / 100
        return items.mapIndexed { i, t ->
            val s = t.scale * size
            val (halfW, halfH) = when (t.kind) { Kind.CROSS -> 7f to 7f; Kind.STICK -> (t.radius ?: 6f).let { it to it }; else -> t.shape.halfW to t.shape.halfH }
            val r = halfH * u * s
            Control("$i", t.kind, t.acts, t.x * w, t.y * h, r, (halfW - halfH) * u * s, t.name, if (t.kind == Kind.BUTTON) t.shape.corner else 1f, t.stays, t.area?.let { it * w / r } ?: 2.1f, t.picture)
        } + menu(w, h, size * minOf(h / 440f, 1.15f))
    }

    /** Whether it plays a controller at all; else a free finger is always a mouse's. */
    val pad get() = built != null && id == PAD || items.any { it.acts.any(Act::isPad) }

    fun toJson() = JSONObject().put("id", 1).put("name", name).put("cursorSpeed", 1).put("elements", JSONArray(items.map { t ->
        JSONObject().put("type", when (t.kind) { Kind.CROSS -> "D_PAD"; Kind.STICK -> if (t.area != null) "DYNAMIC_STICK" else "STICK"; else -> "BUTTON" }).put("shape", t.shape.file)
            .put("bindings", JSONArray((t.acts.map(Names::file) + List(4) { "NONE" }).take(maxOf(4, t.acts.size)))).put("scale", t.scale.toDouble()).put("x", t.x.toDouble()).put("y", t.y.toDouble())
            .put("toggleSwitch", t.stays).put("text", t.label).put("iconId", t.picture?.toIntOrNull() ?: 0)
            .apply { t.area?.let { put("areaWidthRatio", it * 2.0); put("areaHeightRatio", it * 2.0); put("stickRadiusRatio", (t.radius ?: 6f) / 100.0) } }
    })).apply { if (pictures.isNotEmpty()) put("customIcons", JSONArray(pictures.map { (k, v) -> JSONObject().put("id", k).put("png", v) })) }

    fun with(items: List<Item>, name: String = this.name) = Layout(id, name, items, pictures)
    fun save() { file(id).apply { parentFile!!.mkdirs() }.writeText(toJson().toString()) }

    companion object {
        const val PAD = "pad"
        const val KEYS = "keys"
        private val pad = Layout(PAD, "Controller", emptyList(), built = ::controls)
        private val keys = Layout(KEYS, "Keyboard and mouse", emptyList(), built = ::keyControls)
        private val folder get() = File(Paths.files, "layouts")
        private fun file(id: String) = File(folder, "$id.icp")

        fun all(): List<Layout> = listOf(pad, keys) + folder.listFiles().orEmpty().filter { it.extension == "icp" }.mapNotNull { f -> runCatching { read(JSONObject(f.readText()), f.nameWithoutExtension) }.getOrNull() }.sortedBy { it.name.lowercase() }
        /** Null: the one for all games. */
        fun of(id: String?): Layout = when (id ?: Settings.layout) { null, PAD -> pad; KEYS -> keys; else -> (id ?: Settings.layout!!).let { runCatching { read(JSONObject(file(it).readText()), it) }.getOrDefault(pad) } }
        fun remove(l: Layout) { if (l.own) file(l.id).delete() }

        private fun free(name: String): String { val have = all().map { it.name }.toSet(); return if (name !in have) name else (2..99).map { "$name $it" }.first { it !in have } }

        /** Keeps [text], a layout from a file or from the net, under a name of its own. */
        fun take(text: String, name: String): Layout {
            val l = read(JSONObject(text), "l" + System.currentTimeMillis().toString(36))
            if (l.items.isEmpty()) throw java.io.IOException("There are no on-screen buttons in this file")
            return Layout(l.id, free(l.name.ifBlank { name }), l.items, l.pictures).also { it.save() }
        }

        /** The user's own version of [l], to be changed. */
        fun copy(l: Layout, w: Float, h: Float): Layout {
            val u = w / 100
            val items = if (l.own) l.items else l.controls(w, h, 1f).filter { it.kind != Kind.MENU }.map { c ->
                val shape = if (c.wide > 0) Item.Shape.LONG else Item.Shape.ROUND
                Item(c.kind, c.acts, c.x / w, c.y / h, c.r / u / when (c.kind) { Kind.CROSS -> 7f; Kind.STICK -> 6f; else -> shape.halfH }, shape)
            }
            return Layout("l" + System.currentTimeMillis().toString(36), free(if (l.own) l.name else "My " + l.name.lowercase()), items, l.pictures).also { it.save() }
        }

        fun read(o: JSONObject, id: String): Layout {
            val hidden = o.optJSONArray("groups").let { a -> if (a == null) emptySet() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { !it.optBoolean("visible", true) }.map { it.optString("name") }.toSet() }
            val pictures = o.optJSONArray("customIcons").let { a -> if (a == null) emptyMap() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { it.optString("png").isNotEmpty() }.associate { it.optString("id") to it.getString("png") } }
            val list = o.optJSONArray("elements") ?: JSONArray()
            val items = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { it.optString("groupId") !in hidden }.flatMap { e -> item(e, pictures.keys) }
            return Layout(id, o.optString("name"), items, pictures.filterKeys { k -> items.any { it.picture == k } })
        }

        private fun item(e: JSONObject, pictures: Set<String>): List<Item> {
            val raw = e.optJSONArray("bindings") ?: JSONArray()
            val acts = (0 until raw.length()).map { Names.act(raw.optString(it)) }
            val x = e.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f); val y = e.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
            val scale = e.optDouble("scale", 1.0).toFloat().coerceIn(0.3f, 4f)
            val shape = Item.Shape.entries.firstOrNull { it.file == e.optString("shape") } ?: Item.Shape.ROUND
            fun four() = (acts + List(4) { 0 }).take(4)
            return when (e.optString("type")) {
                "D_PAD" -> listOf(Item(Kind.CROSS, four(), x, y, scale))
                "STICK", "TRACKPAD" -> listOf(Item(Kind.STICK, four(), x, y, scale))
                "DYNAMIC_STICK" -> listOf(Item(Kind.STICK, four(), x, y, scale, area = (minOf(e.optDouble("areaWidthRatio", 0.3), e.optDouble("areaHeightRatio", 0.55) * 0.56) / 2).toFloat(), radius = (e.optDouble("stickRadiusRatio", 0.06) * 100).toFloat().coerceIn(3f, 12f)))
                // Everywhere beside the controls a finger is a mouse anyway.
                "MOUSE_AREA", "BUTTON_GRID" -> emptyList()
                // A strip of letters or numbers to scroll through: its first ones as buttons.
                "RANGE_BUTTON" -> {
                    val all = when (e.optString("range")) { "FROM_0_TO_9" -> (1..9).map { "KEY_$it" } + "KEY_0"; "FROM_F1_TO_F12" -> (1..12).map { "KEY_F$it" }; "FROM_NP0_TO_NP9" -> (0..9).map { "KEY_KP_$it" }; else -> ('A'..'Z').map { "KEY_$it" } }
                    val n = acts.size.coerceIn(1, all.size); val up = e.optInt("orientation") == 1
                    all.take(n).mapIndexed { i, k -> val off = (i - (n - 1) / 2f) * 4.2f * scale / 100; Item(Kind.BUTTON, listOf(Names.act(k)), if (up) x else x + off, if (up) y + off * 1.78f else y, scale * 0.8f, Item.Shape.SQUARE) }
                }
                else -> {
                    val more = e.optJSONArray("combos").let { c -> if (c == null) emptyList() else (0 until c.length()).mapNotNull { c.optJSONArray(it) }.filter { it.optInt(0) == 0 }.flatMap { p -> p.optJSONArray(1).let { a -> if (a == null) emptyList() else (0 until a.length()).map { Names.act(a.optString(it)) } } } }
                    val does = (acts.take(if (e.optString("type") == "EXPANDABLE_BUTTON") 1 else 4) + more).filter { it != 0 }.distinct()
                    if (does.isEmpty()) emptyList() else listOf(Item(Kind.BUTTON, does, x, y, scale, shape, e.optString("text"), e.optBoolean("toggleSwitch"), e.optInt("iconId").toString().takeIf { it in pictures }))
                }
            }
        }

        // ---- layouts others have made

        class Shared(val title: String, val author: String, val section: String, val url: String)
        private const val SHARED = "https://github.com/The412Banner/winlator-contents/releases/download/input-controls/"

        fun shared(): List<Shared> = Components.open(SHARED + "index.json").use { JSONObject(it.reader().readText()) }.getJSONArray("sections").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.flatMap { s ->
            s.getJSONArray("items").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }.filter { it.optString("type") != "controller" }.map { Shared(it.optString("title"), it.optString("author"), s.optString("title"), SHARED + it.getString("file").split('/').joinToString("/") { p -> java.net.URLEncoder.encode(p, "UTF-8").replace("+", "%20") }) }
        }
        fun load(s: Shared): String = Components.open(s.url).use { it.reader().readText() }
    }
}

/** The names of everything a control can do: in files, on buttons and in lists. */
object Names {
    class Entry(val act: Int, val file: String, val short: String, val long: String = short)

    private fun k(code: Int, file: String, short: String, long: String = short) = Entry(Keys.scan(code), "KEY_$file", short, long)
    val keyboard: List<Entry> = listOf(k(KeyEvent.KEYCODE_ESCAPE, "ESC", "Esc"), k(KeyEvent.KEYCODE_ENTER, "ENTER", "Enter"), k(KeyEvent.KEYCODE_SPACE, "SPACE", "Space"), k(KeyEvent.KEYCODE_TAB, "TAB", "Tab"),
        k(KeyEvent.KEYCODE_SHIFT_LEFT, "SHIFT_L", "Shift"), k(KeyEvent.KEYCODE_CTRL_LEFT, "CTRL_L", "Ctrl"), k(KeyEvent.KEYCODE_ALT_LEFT, "ALT_L", "Alt"), k(KeyEvent.KEYCODE_DEL, "BKSP", "Back", "Backspace"),
        k(KeyEvent.KEYCODE_DPAD_UP, "UP", "↑", "Arrow up"), k(KeyEvent.KEYCODE_DPAD_RIGHT, "RIGHT", "→", "Arrow right"), k(KeyEvent.KEYCODE_DPAD_DOWN, "DOWN", "↓", "Arrow down"), k(KeyEvent.KEYCODE_DPAD_LEFT, "LEFT", "←", "Arrow left")) +
        ('A'..'Z').map { k(KeyEvent.KEYCODE_A + (it - 'A'), "$it", "$it") } + ('0'..'9').map { k(KeyEvent.KEYCODE_0 + (it - '0'), "$it", "$it") } + (1..12).map { k(KeyEvent.KEYCODE_F1 + it - 1, "F$it", "F$it") } +
        listOf(k(KeyEvent.KEYCODE_INSERT, "INSERT", "Ins", "Insert"), k(KeyEvent.KEYCODE_FORWARD_DEL, "DEL", "Del", "Delete"), k(KeyEvent.KEYCODE_MOVE_HOME, "HOME", "Home"), k(KeyEvent.KEYCODE_MOVE_END, "END", "End"), k(KeyEvent.KEYCODE_PAGE_UP, "PG_UP", "PgUp", "Page up"), k(KeyEvent.KEYCODE_PAGE_DOWN, "PG_DOWN", "PgDn", "Page down"),
            k(KeyEvent.KEYCODE_SHIFT_RIGHT, "SHIFT_R", "Shift", "Right Shift"), k(KeyEvent.KEYCODE_CTRL_RIGHT, "CTRL_R", "Ctrl", "Right Ctrl"), k(KeyEvent.KEYCODE_ALT_RIGHT, "ALT_R", "Alt", "Right Alt"), k(KeyEvent.KEYCODE_CAPS_LOCK, "CAPS_LOCK", "Caps", "Caps Lock"), k(KeyEvent.KEYCODE_NUM_LOCK, "NUM_LOCK", "Num", "Num Lock"), Entry(0x137, "KEY_PRTSCN", "Prt", "Print"),
            k(KeyEvent.KEYCODE_GRAVE, "GRAVE", "`"), k(KeyEvent.KEYCODE_MINUS, "MINUS", "-"), k(KeyEvent.KEYCODE_LEFT_BRACKET, "BRACKET_LEFT", "["), k(KeyEvent.KEYCODE_RIGHT_BRACKET, "BRACKET_RIGHT", "]"), k(KeyEvent.KEYCODE_BACKSLASH, "BACKSLASH", "\\"), k(KeyEvent.KEYCODE_SLASH, "SLASH", "/"), k(KeyEvent.KEYCODE_SEMICOLON, "SEMICOLON", ";"), k(KeyEvent.KEYCODE_APOSTROPHE, "APOSTROPHE", "'"), k(KeyEvent.KEYCODE_COMMA, "COMMA", ","), k(KeyEvent.KEYCODE_PERIOD, "PERIOD", "."), k(KeyEvent.KEYCODE_NUMPAD_ADD, "KP_ADD", "+", "Number pad +")) +
        (0..9).map { k(KeyEvent.KEYCODE_NUMPAD_0 + it, "KP_$it", "$it", "Number pad $it") }

    val mouse = listOf(Entry(Act.LEFT, "MOUSE_LEFT_BUTTON", "", "Left button"), Entry(Act.RIGHT, "MOUSE_RIGHT_BUTTON", "", "Right button"), Entry(Act.MIDDLE, "MOUSE_MIDDLE_BUTTON", "Mid", "Middle button"), Entry(Act.WHEEL_UP, "MOUSE_SCROLL_UP", "Wh ↑", "Wheel up"), Entry(Act.WHEEL_DOWN, "MOUSE_SCROLL_DOWN", "Wh ↓", "Wheel down")) +
        listOf("UP" to "up", "RIGHT" to "right", "DOWN" to "down", "LEFT" to "left").mapIndexed { i, (f, n) -> Entry(Act.MOVE + i, "MOUSE_MOVE_$f", "↑→↓←"[i].toString(), "Pointer $n") } + Entry(Act.TYPE, "SHOW_ANDROID_KEYBOARD", "⌨", "Phone's keyboard")

    val pad = listOf("A", "B", "X", "Y", "L1", "R1", "SELECT", "START", "L3", "R3").mapIndexed { i, n -> Entry(Act.PAD or i, "GAMEPAD_BUTTON_$n", n, if (n.length > 2) n.lowercase().replaceFirstChar { it.uppercase() } else n) } + Entry(Act.TRIGGER, "GAMEPAD_BUTTON_L2", "L2") + Entry(Act.TRIGGER + 1, "GAMEPAD_BUTTON_R2", "R2") +
        listOf(Triple(Act.CROSS, "DPAD", "D-pad"), Triple(Act.STICK_L, "LEFT_THUMB", "Left stick"), Triple(Act.STICK_R, "RIGHT_THUMB", "Right stick")).flatMap { (a, f, n) -> listOf("UP" to "up", "RIGHT" to "right", "DOWN" to "down", "LEFT" to "left").mapIndexed { i, (d, w) -> Entry(a + i, "GAMEPAD_${f}_$d", "↑→↓←"[i].toString(), "$n $w") } }

    private val all = keyboard + mouse + pad
    private val byFile = all.associateBy { it.file }
    private val byAct = all.associateBy { it.act }

    /** 0 = nothing, also for names we do not know. */
    fun act(file: String): Int = (byFile[file] ?: byFile[file + "_L"])?.act ?: 0
    fun file(act: Int) = byAct[act]?.file ?: "NONE"
    fun long(act: Int) = byAct[act]?.long ?: "Nothing"
    fun short(acts: List<Int>) = acts.mapNotNull { byAct[it]?.short }.joinToString("+")
}
