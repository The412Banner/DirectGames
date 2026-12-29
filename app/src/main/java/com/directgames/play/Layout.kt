package com.directgames.play

import android.view.KeyEvent
import com.directgames.core.Components
import com.directgames.core.Paths
import com.directgames.core.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Base64

/**
 * One control of a layout. Places are parts of the screen and sizes count in hundredths of its
 * width, as in Winlator's files.
 */
data class Item(
    val kind: Kind, val acts: List<Int>, val x: Float, val y: Float, val scale: Float = 1f, val shape: Shape = Shape.ROUND, val label: String = "",
    val stays: Boolean = false, val drawing: Drawing = Drawing(), /** A stick that is caught in an area this large. */ val area: Float? = null, val radius: Float? = null,
) {
    enum class Shape(val title: String, val file: String, val halfW: Float, val halfH: Float, val corner: Float) {
        ROUND("Round", "CIRCLE", 3f, 3f, 1f), LONG("Long", "ROUND_RECT", 4f, 2f, 1f), BAR("Bar", "RECT", 4f, 2f, 0.35f), SQUARE("Square", "SQUARE", 2.5f, 2.5f, 0.35f)
    }
    val name get() = label.ifEmpty { if (kind == Kind.BUTTON) Names.short(acts) else "" }
}

/** A set of on-screen controls. The user's are Winlator's .icp files, so other apps can read them, too. [accent]: the colour a shared one asks for. */
class Layout(val id: String, val name: String, val items: List<Item>, val pictures: Map<Int, Picture> = emptyMap(), val accent: Int? = null, private val built: ((Float, Float, Float) -> List<Control>)? = null) {
    val own get() = built == null

    /** Everything on a screen of [w] x [h] dp. */
    fun controls(w: Float, h: Float, size: Float): List<Control> {
        built?.let { return it(w, h, size) }
        val u = w / 100
        return items.mapIndexed { i, t ->
            val s = t.scale * size
            val (halfW, halfH) = when (t.kind) { Kind.CROSS -> 7f to 7f; Kind.STICK -> (t.radius ?: 6f).let { it to it }; else -> t.shape.halfW to t.shape.halfH }
            val r = halfH * u * s
            Control("$i", t.kind, t.acts, t.x * w, t.y * h, r, (halfW - halfH) * u * s, t.name, if (t.kind == Kind.BUTTON) t.shape.corner else 1f, t.stays, t.area?.let { it * w / r } ?: 2.1f, t.drawing)
        }.sortedBy { it.idle } + menu(w, h, size * minOf(h / 440f, 1.15f))
    }

    /** Whether it plays a controller at all; else a free finger is always a mouse's. */
    val pad get() = built != null && id == PAD || items.any { it.acts.any(Act::isPad) }

    /** The numbers of the pictures it shows. */
    val shown get() = items.flatMap { listOf(it.drawing.picture, it.drawing.knob) }.filter { it > 0 }.toSet()

    /**
     * [kept]: for our own folder, where the pictures are files beside it. Else they are inside, as in Bannerlator's
     * .icpx. It has none for sticks and leaves those out when it reads the file.
     */
    fun toJson(kept: Boolean = false): JSONObject = JSONObject().put("id", 1).put("name", name).put("cursorSpeed", 1).put("elements", JSONArray(items.map { t ->
        JSONObject().put("type", when (t.kind) { Kind.CROSS -> "D_PAD"; Kind.STICK -> if (t.area != null) "DYNAMIC_STICK" else "STICK"; else -> "BUTTON" }).put("shape", t.shape.file)
            .put("bindings", JSONArray((t.acts.map(Names::file) + List(4) { "NONE" }).take(maxOf(4, t.acts.size)))).put("scale", t.scale.toDouble()).put("x", t.x.toDouble()).put("y", t.y.toDouble())
            .put("toggleSwitch", t.stays).put("text", t.label).put("iconId", if (t.kind == Kind.BUTTON) number(t.drawing.picture) else 0)
            .put("customIconTintEnabled", t.drawing.tint).put("customIconAsButton", t.drawing.bare)
            .apply { if (t.kind == Kind.STICK) { number(t.drawing.picture).let { if (it > 0) put("stickBaseIconId", it) }; number(t.drawing.knob).let { if (it > 0) put("stickKnobIconId", it) } } }
            .apply { t.area?.let { put("areaWidthRatio", it * 2.0); put("areaHeightRatio", it * 2.0); put("stickRadiusRatio", (t.radius ?: 6f) / 100.0) } }
    })).apply {
        accent?.let { put("customAccentEnabled", true).put("customAccentColor", it) }
        val have = shown.let { s -> pictures.filterKeys { it in s } }
        if (have.isNotEmpty()) put("customIcons", JSONArray(have.map { (k, v) -> JSONObject().put("id", k).apply { if (kept) put("file", v.name) else put("png", Base64.getEncoder().encodeToString(v.bytes)) } }))
        if (!kept && have.isNotEmpty()) put("format", "bannerlator.icpx").put("formatVersion", 1).put("minReaderVersion", 1)
    }

    /** Bannerlator refuses a file that names a picture it has not. */
    private fun number(id: Int) = if (id in OWN && id !in pictures) 0 else id

    fun with(items: List<Item> = this.items, name: String = this.name, pictures: Map<Int, Picture> = this.pictures) = Layout(id, name, items, pictures, accent)

    fun save() = synchronized(Layout) {
        for ((k, p) in pictures) if (k in shown) p.keep()
        val part = File(folder.apply { mkdirs() }, "$id.part")
        part.writeText(toJson(kept = true).toString())
        if (!part.renameTo(file(id))) throw java.io.IOException("The layout could not be saved")
    }

    companion object {
        const val PAD = "pad"
        const val KEYS = "keys"
        private val pad = Layout(PAD, "Controller", emptyList(), built = ::controls)
        private val keys = Layout(KEYS, "Keyboard and mouse", emptyList(), built = ::keyControls)
        private val folder get() = File(Paths.files, "layouts")
        private fun file(id: String) = File(folder, "$id.icp")
        private fun files() = folder.listFiles().orEmpty().filter { it.extension == "icp" }
        /** The numbers a layout's own pictures can have, as in Bannerlator. */
        val OWN = 100..255

        fun all(): List<Layout> = listOf(pad, keys) + files().mapNotNull { f -> runCatching { read(JSONObject(f.readText()), f.nameWithoutExtension) }.getOrNull() }.sortedBy { it.name.lowercase() }
        /** Null: the one for all games. */
        fun of(id: String?): Layout = when (id ?: Settings.layout) { null, PAD -> pad; KEYS -> keys; else -> (id ?: Settings.layout!!).let { runCatching { read(JSONObject(file(it).readText()), it) }.getOrDefault(pad) } }
        fun remove(l: Layout) { if (l.own) synchronized(this) { file(l.id).delete() }; sweep() }

        /** Takes away the pictures no layout uses any more; none if one of the layouts cannot be read. */
        fun sweep() = synchronized(this) { runCatching { Picture.sweep(files().flatMap { f -> read(JSONObject(f.readText()), "").pictures.values.map { it.name } }.toSet()) }; Unit }

        /** Layouts from before pictures were files of their own were too large to be read again and again. */
        fun settle() = synchronized(this) { for (f in files()) if (f.length() > 100_000) runCatching { small(read(JSONObject(f.readText()), f.nameWithoutExtension)).save() } }

        /** With its pictures no larger than needed, and without those that are none. */
        fun small(l: Layout) = l.with(pictures = l.pictures.mapNotNull { (k, p) -> if (p.loose) Picture.small(p.bytes)?.let { k to it } else if (p.file.isFile) k to p else null }.toMap())

        private fun free(name: String): String { val have = all().map { it.name }.toSet(); return if (name !in have) name else (2..99).map { "$name $it" }.first { it !in have } }

        /** Keeps [l], a layout from a file or from the net, under a name of its own. */
        fun take(l: Layout) = Layout("l" + System.currentTimeMillis().toString(36), free(l.name), l.items, l.pictures, l.accent).also { it.save() }

        /** The user's own version of [l], to be changed. */
        fun copy(l: Layout, w: Float, h: Float): Layout {
            val u = w / 100
            val items = if (l.own) l.items else l.controls(w, h, 1f).filter { it.kind != Kind.MENU }.map { c ->
                val shape = if (c.wide > 0) Item.Shape.LONG else Item.Shape.ROUND
                Item(c.kind, c.acts, c.x / w, c.y / h, c.r / u / when (c.kind) { Kind.CROSS -> 7f; Kind.STICK -> 6f; else -> shape.halfH }, shape, if (c.kind == Kind.BUTTON && c.label != Names.short(c.acts) && c.acts.none { it == Act.PAD + 6 || it == Act.PAD + 7 }) c.label else "")
            }
            return Layout("l" + System.currentTimeMillis().toString(36), free(if (l.own) l.name else com.directgames.core.Words.of("My {}", com.directgames.core.Words.of(l.name).lowercase())), items, l.pictures, l.accent).also { it.save() }
        }

        fun read(o: JSONObject, id: String): Layout {
            val hidden = o.optJSONArray("groups").let { a -> if (a == null) emptySet() else (0 until a.length()).mapNotNull { a.optJSONObject(it) }.filter { !it.optBoolean("visible", true) }.map { it.optString("name") }.toSet() }
            val icons = o.optJSONArray("customIcons").let { a -> if (a == null) emptyList() else (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
            // Our first versions wrote these numbers as text, and always showed the picture alone.
            val old = icons.any { it.opt("id") is String }
            val pictures = icons.mapNotNull { i ->
                val p = if (i.has("file")) Picture.kept(i.optString("file")) else i.optString("png").takeIf { it.length in 1..8_388_608 }?.let { t -> runCatching { Picture(Base64.getMimeDecoder().decode(t)) }.getOrNull() }
                p?.let { icon(i, "id") to it }
            }.filter { it.first in OWN }.toMap()
            val list = o.optJSONArray("elements") ?: JSONArray()
            val items = (0 until list.length()).mapNotNull { list.optJSONObject(it) }.filter { it.optString("groupId") !in hidden }.flatMap { e -> item(e, pictures.keys, old) }
            val accent = if (o.optBoolean("customAccentEnabled")) o.optLong("customAccentColor", 0xFF0055FF).toInt() or 0xFF000000.toInt() else null
            return Layout(id, o.optString("name"), items, pictures, accent).let { l -> l.with(pictures = pictures.filterKeys { it in l.shown }) }
        }

        /** Old files have the higher numbers as negative ones. */
        private fun icon(o: JSONObject, key: String) = o.optInt(key).let { if (it in -128..-1) it and 0xff else it }

        private fun item(e: JSONObject, pictures: Set<Int>, old: Boolean): List<Item> {
            fun number(key: String) = icon(e, key).let { if (it in 1..Drawing.BUILT || it in pictures) it else 0 }
            fun drawing(picture: String, knob: String?) = Drawing(number(picture), if (knob == null) 0 else number(knob), e.optBoolean("customIconTintEnabled", !old), e.optBoolean("customIconAsButton", old))
            val raw = e.optJSONArray("bindings") ?: JSONArray()
            val acts = (0 until raw.length()).map { Names.act(raw.optString(it)) }
            val x = e.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f); val y = e.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
            val scale = e.optDouble("scale", 1.0).toFloat().coerceIn(0.3f, 4f)
            val shape = Item.Shape.entries.firstOrNull { it.file == e.optString("shape") } ?: Item.Shape.ROUND
            fun four() = (acts + List(4) { 0 }).take(4)
            return when (e.optString("type")) {
                "D_PAD" -> listOf(Item(Kind.CROSS, four(), x, y, scale))
                "STICK", "TRACKPAD" -> listOf(Item(Kind.STICK, four(), x, y, scale, drawing = drawing("stickBaseIconId", "stickKnobIconId")))
                "DYNAMIC_STICK" -> listOf(Item(Kind.STICK, four(), x, y, scale, drawing = drawing("stickBaseIconId", "stickKnobIconId"), area = (minOf(e.optDouble("areaWidthRatio", 0.3), e.optDouble("areaHeightRatio", 0.55) * 0.56) / 2).toFloat(), radius = (e.optDouble("stickRadiusRatio", 0.06) * 100).toFloat().coerceIn(3f, 12f)))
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
                    val drawing = drawing("iconId", null)
                    if (does.isEmpty() && drawing.picture == 0) emptyList() else listOf(Item(Kind.BUTTON, does, x, y, scale, shape, e.optString("text"), e.optBoolean("toggleSwitch"), drawing))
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
