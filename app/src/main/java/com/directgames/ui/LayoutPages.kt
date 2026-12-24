package com.directgames.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.directgames.core.Settings
import com.directgames.play.*
import com.directgames.play.Layout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Everything about playing by touch and with a controller; in a [game] its layout may be its own. [version] redraws what is no state. */
@Composable
fun ControlLines(layout: String?, game: Boolean, version: Int, changed: () -> Unit, redraw: () -> Unit, onEdit: () -> Unit, onPick: (String?) -> Unit) = version.let {
    Pick("On-screen buttons", listOf(Option("Without a controller", "auto"), Option("Always", "on"), Option("Off", "off")), Settings.touchButtons) { Settings.touchButtons = it; changed() }
    LayoutLines(layout, game, onEdit) { onPick(it); changed() }
    if (Settings.touchButtons != "off") {
        Pick("Button size", percents(70, 80, 90, 100, 110, 120), Settings.touchSize) { Settings.touchSize = it; redraw(); changed() }
        Pick("Button opacity", percents(20, 40, 60, 80, 100), Settings.touchOpacity) { Settings.touchOpacity = it; redraw(); changed() }
    }
    Pick("Touch", listOf(Option("Direct", false), Option("Touchpad", true)), Settings.touchpad) { Settings.touchpad = it; changed() }
    Line("Keyboard in text boxes", onOff(Settings.autoKeyboard)) { Settings.autoKeyboard = !Settings.autoKeyboard; changed() }
    Pick("Pointer speed", percents(60, 90, 120, 160, 200), Settings.pointerSpeed) { Settings.pointerSpeed = it; changed() }
    Pick("Vibration", percents(0, 50, 75, 100, off = true), Settings.vibration) { Settings.vibration = it; changed() }
    Pick("Stick dead zone", percents(0, 5, 10, 15, 20, off = true), Settings.deadZone) { Settings.deadZone = it; changed() }
    Line("Swap A/B and X/Y", onOff(Settings.swapButtons)) { Settings.swapButtons = !Settings.swapButtons; changed() }
}

/** Choosing a layout, changing it, getting others. [game]: it may also follow the app's. */
@Composable
fun LayoutLines(id: String?, game: Boolean, onEdit: () -> Unit, onPick: (String?) -> Unit) {
    val context = LocalContext.current
    var version by remember { mutableIntStateOf(0) }
    val all = remember(version, id) { Layout.all() }
    val now = remember(version, id, Settings.layout) { Layout.of(id) }
    var get by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf(false) }
    Pick("Button layout", (if (game) listOf(Option<String?>("As in the app", null, Layout.of(null).name)) else emptyList()) + all.map { Option<String?>(it.name, it.id) }, if (game) id else now.id) { onPick(it) }
    Line(if (now.own) "Edit layout" else "Make my own") { onEdit() }
    Line("Get layouts") { get = true }
    if (now.own) {
        Line("Share layout") { share(context, now) }
        Line("Delete layout", warn = true) { remove = true }
    }
    if (get) GetLayouts({ get = false; version++ }) { l -> get = false; version++; onPick(l.id) }
    if (remove) Sheet("Delete ${now.name}?", { remove = false }, bottom = { PillButton("Keep") { remove = false }; PillButton("Delete", main = true) { Layout.remove(now); remove = false; version++; onPick(null) } }) {}
}

private fun share(c: Context, l: Layout) {
    val to = java.io.File(android.os.Environment.getExternalStorageDirectory(), "DirectGames/Layouts/${l.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").ifBlank { "Layout" }}.icp")
    val ok = runCatching { to.parentFile!!.mkdirs(); to.writeText(l.toJson().toString()) }.isSuccess
    Toast.makeText(c, if (ok) "Saved in DirectGames/Layouts" else "The file could not be written", Toast.LENGTH_LONG).show()
}

/** Layouts from files (Winlator's .icp, Bannerlator's .icpx) and those others have shared. */
@Composable
private fun GetLayouts(onClose: () -> Unit, onTaken: (Layout) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var typing by remember { mutableStateOf(false) }
    var look by remember { mutableStateOf<Pair<Layout, String>?>(null) }
    var wrong by remember { mutableStateOf<String?>(null) }
    val list by produceState<List<Layout.Companion.Shared>?>(null) { value = withContext(Dispatchers.IO) { runCatching { Layout.shared() }.onFailure { wrong = "No connection" }.getOrDefault(emptyList()) } }
    fun open(name: String, text: suspend () -> String) {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { val t = text(); Layout.read(JSONObject(t), "look").let { if (it.items.isEmpty()) throw java.io.IOException("There are no on-screen buttons in this file"); Layout("look", it.name.ifBlank { name }, it.items, it.pictures) to t } } }
                .onSuccess { look = it }.onFailure { Toast.makeText(context, if (it is java.io.IOException) it.message ?: "No connection" else "This is no layout", Toast.LENGTH_LONG).show() }
        }
    }
    val seen = look
    when {
        seen != null -> Sheet(seen.first.name, { look = null }, bottom = { PillButton("Add", main = true) { runCatching { Layout.take(seen.second, seen.first.name) }.onSuccess(onTaken).onFailure { Toast.makeText(context, it.message, Toast.LENGTH_LONG).show() } } }) { LayoutPicture(seen.first) }
        file -> FilePicker("Layout file", { file = false }, folder = false, accept = { it.extension.lowercase() in setOf("icp", "icpx", "json") }) { f -> file = false; open(f.nameWithoutExtension) { if (f.length() > 20_000_000) throw java.io.IOException("This file is too large"); f.readText() } }
        typing -> TextSheet("Search", search, { typing = false }) { search = it; typing = false }
        else -> Sheet("Get layouts", onClose, scroll = false, part = list != null) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item { Line("From this phone", icon = { Drawn(com.directgames.R.drawable.folder) }) { file = true } }
                item { Line("Search", search.ifEmpty { null }) { typing = true } }
                val l = list
                if (l == null) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
                wrong?.let { w -> item { Text(w, Modifier.padding(12.dp), color = Color.White) } }
                items(l.orEmpty().filter { search.isBlank() || it.title.contains(search.trim(), true) }) { s -> Line(s.title, s.author) { open(s.title) { Layout.load(s) } } }
            }
        }
    }
}

/** A layout in small. */
@Composable
fun LayoutPicture(l: Layout) {
    val measure = rememberTextMeasurer()
    Canvas(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF1B2436), RoundedCornerShape(14.dp))) {
        val w = 832f; val k = size.width / w
        for (c in l.controls(w, w * 9 / 16, 1f)) {
            val r = c.r * k; val half = r + c.wide * k; val at = Offset(c.x * k, c.y * k)
            drawRoundRect(Color(0xCC2B3342), at - Offset(half, r), Size(half * 2, r * 2), CornerRadius(r * c.corner))
            drawRoundRect(Color(0x66FFFFFF), at - Offset(half, r), Size(half * 2, r * 2), CornerRadius(r * c.corner), style = Stroke(1f))
            val word = when { c.kind == Kind.CROSS -> "✚"; c.kind == Kind.STICK -> "●"; c.kind == Kind.MENU -> "≡"; c.label.isNotEmpty() -> c.label; c.acts.contains(Act.LEFT) -> "M1"; c.acts.contains(Act.RIGHT) -> "M2"; else -> "" }
            val t = measure.measure(word.take(8), TextStyle(Color.White, (r * 0.8f / density / fontScale).coerceIn(5f, 16f).sp), maxLines = 1)
            drawText(t, topLeft = at - Offset(t.size.width / 2f, t.size.height / 2f))
        }
    }
}

/** What stands over the controls while they are changed. */
@Composable
fun EditorPanel(e: LayoutEditor) {
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 6.dp).background(Color(0xD9121828), RoundedCornerShape(50)).padding(5.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Add") { adding = true }
            PillButton("Name") { naming = true }
            PillButton("Done", main = true) { e.done() }
        }
    }
    if (naming) TextSheet("Name", e.layout.name, { naming = false }) { if (it.isNotBlank()) e.name(it.trim()); naming = false }
    if (adding) Sheet("Add", { adding = false }) {
        for ((name, item) in listOf("Button" to Item(Kind.BUTTON, listOf(Act.PAD), 0.5f, 0.45f), "D-pad" to Item(Kind.CROSS, Act.four(Act.CROSS), 0.5f, 0.45f), "Stick" to Item(Kind.STICK, Act.four(Act.STICK_L), 0.5f, 0.45f))) Line(name) { adding = false; e.add(item) }
    }
    val n = e.picked
    val t = n?.let { e.layout.items.getOrNull(it) }
    if (n != null && t != null) ItemSheet(t, { e.picked = null }, { how -> e.change(n, how) }, { e.again(n) }) { e.remove(n) }
}

private val fours = listOf("Left stick" to Act.four(Act.STICK_L), "Right stick" to Act.four(Act.STICK_R), "D-pad" to Act.four(Act.CROSS), "W A S D" to Act.WASD, "Arrow keys" to Act.ARROWS, "Mouse" to Act.four(Act.MOVE))

@Composable
private fun ItemSheet(t: Item, onClose: () -> Unit, change: ((Item) -> Item) -> Unit, again: () -> Unit, remove: () -> Unit) {
    var side by remember { mutableStateOf<Int?>(null) }
    var naming by remember { mutableStateOf(false) }
    val s = side
    when {
        naming -> TextSheet("Label", t.label, { naming = false }) { w -> change { it.copy(label = w.trim(), picture = null) }; naming = false }
        s == -1 -> ActSheet(t.acts, several = true, { side = null }) { a -> change { it.copy(acts = a) } }
        s != null -> ActSheet(listOf(t.acts[s]), several = false, { side = null }) { a -> change { it.copy(acts = it.acts.mapIndexed { i, old -> if (i == s) a.firstOrNull() ?: 0 else old }) }; side = null }
        else -> Sheet(when (t.kind) { Kind.CROSS -> "D-pad"; Kind.STICK -> "Stick"; else -> "Button" }, onClose, bottom = { PillButton("Copy") { again() }; PillButton("Delete") { remove() } }) {
            if (t.kind == Kind.BUTTON) {
                Line("Action", t.acts.joinToString(" + ") { Names.long(it) }.ifEmpty { "Nothing" }) { side = -1 }
                Line("Label", t.label.ifEmpty { "Automatic" }) { naming = true }
                Pick("Shape", Item.Shape.entries.map { Option(it.title, it) }, t.shape) { v -> change { it.copy(shape = v) } }
                Line("Stays pressed", onOff(t.stays)) { change { it.copy(stays = !it.stays) } }
            } else {
                Pick("Action", fours.map { Option(it.first, it.second) } + if (fours.none { it.second == t.acts }) listOf(Option("Own", t.acts)) else emptyList(), t.acts) { v -> change { it.copy(acts = v) } }
                listOf("Up", "Right", "Down", "Left").forEachIndexed { i, name -> Line(name, Names.long(t.acts.getOrElse(i) { 0 })) { side = i } }
            }
            Pick("Size", percents(50, 60, 70, 80, 90, 100, 115, 130, 150, 175, 200, 250, 300), (t.scale * 100).toInt()) { v -> change { it.copy(scale = v / 100f) } }
        }
    }
}

/** What a control does: a key, the mouse or a controller's button; [several] may be pressed together. */
@Composable
private fun ActSheet(now: List<Int>, several: Boolean, onClose: () -> Unit, onPick: (List<Int>) -> Unit) {
    var tab by remember { mutableIntStateOf(now.firstOrNull()?.let { if (Act.isPad(it)) 2 else if (it and Act.MOUSE != 0 || it == Act.TYPE) 1 else 0 } ?: 2) }
    var chosen by remember { mutableStateOf(now) }
    var touched by remember { mutableStateOf(false) }
    Sheet("Action", onClose, scroll = false, tabs = listOf("Keyboard", "Mouse", "Controller"), tab = tab, onTab = { tab = it }, bottom = if (several) ({ PillButton("Done", main = true) { onClose() } }) else null) {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf(Names.keyboard, Names.mouse, Names.pad)[tab]) { a ->
                Line(a.long, chosen = a.act in chosen) {
                    // The first choice takes the place of what was there, the next ones join it.
                    chosen = when { !several || !touched -> listOf(a.act); a.act in chosen -> chosen - a.act; else -> (chosen + a.act).takeLast(4) }
                    touched = true
                    onPick(chosen)
                }
            }
        }
    }
}
