package com.directgames.ui

import android.content.Context
import com.directgames.core.Words
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.directgames.core.Handling
import com.directgames.core.Settings
import com.directgames.play.*
import com.directgames.play.Layout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.roundToInt

/** Everything about playing by touch and with a controller; in a [game] its layout may be its own. [version] redraws what is no state. */
@Composable
fun ControlLines(how: Handling, layout: String?, game: Boolean, version: Int, changed: () -> Unit, redraw: () -> Unit, onEdit: () -> Unit, onPick: (String?) -> Unit) = version.let {
    ShownPick(how, changed)
    LayoutLines(layout, game, onEdit) { onPick(it); changed() }
    LooksPicks(how, changed, redraw)
    Pick("Touch", listOf(Option("Direct", false), Option("Touchpad", true)), how.touchpad) { how.touchpad = it; changed() }
    Line("Keyboard in text boxes", onOff(how.autoKeyboard)) { how.autoKeyboard = !how.autoKeyboard; changed() }
    Pick("Pointer speed", percents(60, 90, 120, 160, 200), how.pointerSpeed) { how.pointerSpeed = it; changed() }
    RealPadLines(how, changed)
}

@Composable
private fun ShownPick(how: Handling, changed: () -> Unit) = Pick("On-screen buttons", listOf(Option("Without a controller", "auto"), Option("Always", "on"), Option("Off", "off")), how.touchButtons) { how.touchButtons = it; changed() }

@Composable
private fun LooksPicks(how: Handling, changed: () -> Unit, redraw: () -> Unit) {
    if (how.touchButtons == "off") return
    Pick("Button size", percents(70, 80, 90, 100, 110, 120), how.touchSize) { how.touchSize = it; redraw(); changed() }
    Pick("Button opacity", percents(20, 40, 60, 80, 100), how.touchOpacity) { how.touchOpacity = it; redraw(); changed() }
}

@Composable
private fun RealPadLines(how: Handling, changed: () -> Unit) {
    Pick("Vibration", percents(0, 50, 75, 100, off = true), how.vibration) { how.vibration = it; changed() }
    Pick("Stick dead zone", percents(0, 5, 10, 15, 20, off = true), how.deadZone) { how.deadZone = it; changed() }
    Line("Swap A/B and X/Y", onOff(how.swapButtons)) { how.swapButtons = !how.swapButtons; changed() }
}

/** Only what counts for a controller. */
@Composable
fun PadLines(how: Handling, changed: () -> Unit, redraw: () -> Unit) { ShownPick(how, changed); LooksPicks(how, changed, redraw); RealPadLines(how, changed) }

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
    // It stays open: there may be more to look at.
    if (get) GetLayouts({ get = false; version++ }) { l -> version++; onPick(l.id) }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { Layout.settle() } }
    if (remove) Sheet(Words.of("Delete {}?", now.name), { remove = false }, bottom = { PillButton("Keep") { remove = false }; PillButton("Delete", main = true) { Layout.remove(now); remove = false; version++; onPick(null) } }) {}
}

private fun share(c: Context, l: Layout) {
    val to = java.io.File(android.os.Environment.getExternalStorageDirectory(), "DirectGames/Layouts/${l.name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "").ifBlank { "Layout" }}.${if (l.pictures.isEmpty()) "icp" else "icpx"}")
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
    var look by remember { mutableStateOf<Pair<Layout, String?>?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    /** By their addresses. */
    var added by remember { mutableStateOf(emptySet<String>()) }
    var wrong by remember { mutableStateOf<String?>(null) }
    val list by produceState<List<Layout.Companion.Shared>?>(null) { value = withContext(Dispatchers.IO) { runCatching { Layout.shared() }.onFailure { wrong = "No connection" }.getOrDefault(emptyList()) } }
    fun <T> work(name: String, how: () -> T, then: (T) -> Unit) {
        busy = name
        job = scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(how) }
            busy = null
            r.onSuccess(then).onFailure { Toast.makeText(context, if (it is java.io.IOException) it.message ?: "No connection" else "This is no layout", Toast.LENGTH_LONG).show() }
        }
    }
    fun open(name: String, from: String?, text: () -> String) = work(name, {
        val l = Layout.small(Layout.read(JSONObject(text()), "look")).let { if (it.name.isBlank()) it.with(name = name) else it }
        if (l.items.isEmpty()) throw java.io.IOException("There are no on-screen buttons in this file")
        for (id in l.shown) Pictures.of(context, l, id)
        l
    }) { look = it to from }
    val seen = look
    val doing = busy
    when {
        doing != null -> Sheet(doing, { job?.cancel(); busy = null }) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        seen != null -> Sheet(seen.first.name, { look = null }, bottom = { PillButton("Add", main = true) {
            work(seen.first.name, { Layout.take(seen.first) }) { l -> look = null; seen.second?.let { added = added + it }; onTaken(l); Toast.makeText(context, "Added", Toast.LENGTH_SHORT).show() }
        } }) { LayoutPicture(seen.first) }
        file -> FilePicker("Layout file", { file = false }, folder = false, accept = { it.extension.lowercase() in setOf("icp", "icpx", "json") }) { f -> file = false; open(f.nameWithoutExtension, null) { if (f.length() > 100_000_000) throw java.io.IOException("This file is too large"); f.readText() } }
        typing -> TextSheet("Search", search, { typing = false }) { search = it; typing = false }
        else -> Sheet("Get layouts", onClose, scroll = false, part = (list != null) to search) {
            SheetList {
                item { Line("From this phone", icon = { Drawn(com.directgames.R.drawable.folder) }) { file = true } }
                item { Line("Search", search.ifEmpty { null }) { typing = true } }
                val l = list
                if (l == null) item { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
                wrong?.let { w -> item { Text(w, Modifier.padding(12.dp), color = Color.White) } }
                items(l.orEmpty().filter { search.isBlank() || it.title.contains(search.trim(), true) }) { s -> Line(s.title, s.author, chosen = s.url in added, id = s.url) { open(s.title, s.url) { Layout.load(s) } } }
            }
        }
    }
}

/** A layout in small. */
@Composable
fun LayoutPicture(l: Layout) {
    val context = LocalContext.current
    val measure = rememberTextMeasurer()
    val pictures = remember(l) { l.shown.mapNotNull { id -> Pictures.of(context, l, id)?.let { id to it.asImageBitmap() } }.toMap() }
    Canvas(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF3B4A63), RoundedCornerShape(14.dp))) {
        val w = 832f; val k = size.width / w
        for (c in l.controls(w, w * 9 / 16, 1f)) {
            val r = c.r * k; val half = r + c.wide * k; val at = Offset(c.x * k, c.y * k)
            fun draw(p: ImageBitmap, tinted: Boolean, part: Float) {
                val (a, b) = c.fit(p.width, p.height).let { it.first * k * part to it.second * k * part }
                drawImage(p, dstOffset = IntOffset((at.x - a).roundToInt(), (at.y - b).roundToInt()), dstSize = IntSize((a * 2).roundToInt(), (b * 2).roundToInt()), colorFilter = if (tinted) ColorFilter.tint(Color(l.accent ?: c.colour)) else null, filterQuality = FilterQuality.Medium)
            }
            val picture = pictures[c.drawing.picture]
            val knob = pictures[c.drawing.knob]
            if (picture == null || c.kind != Kind.STICK && !c.drawing.alone) {
                drawRoundRect(Color(0xCC2B3342), at - Offset(half, r), Size(half * 2, r * 2), CornerRadius(r * c.corner))
                drawRoundRect(Color(0x66FFFFFF), at - Offset(half, r), Size(half * 2, r * 2), CornerRadius(r * c.corner), style = Stroke(1f))
            }
            if (picture != null) draw(picture, c.drawing.tinted, 1f)
            if (c.kind == Kind.STICK) { if (knob != null) draw(knob, c.drawing.tint, Control.CAP) else if (picture != null) drawCircle(Color(0xFF2B3342), r * Control.CAP, at) }
            if (picture != null || knob != null) continue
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
    if (n != null && t != null) ItemSheet(e, t, { e.picked = null }, { how -> e.change(n, how) }, { e.again(n) }) { e.remove(n) }
}

private val fours = listOf("Left stick" to Act.four(Act.STICK_L), "Right stick" to Act.four(Act.STICK_R), "D-pad" to Act.four(Act.CROSS), "W A S D" to Act.WASD, "Arrow keys" to Act.ARROWS, "Mouse" to Act.four(Act.MOVE))

@Composable
private fun ItemSheet(e: LayoutEditor, t: Item, onClose: () -> Unit, change: ((Item) -> Item) -> Unit, again: () -> Unit, remove: () -> Unit) {
    var side by remember { mutableStateOf<Int?>(null) }
    var naming by remember { mutableStateOf(false) }
    /** Whose picture is being chosen: the button's or the stick's dish, or its cap. */
    var knob by remember { mutableStateOf<Boolean?>(null) }
    val s = side
    val k = knob
    val d = t.drawing
    val own = d.picture in Layout.OWN || d.knob in Layout.OWN
    fun drawing(how: (Drawing) -> Drawing) = change { it.copy(drawing = how(it.drawing)) }
    when {
        k != null -> PictureSheet(e, if (k) "Knob picture" else if (t.kind == Kind.STICK) "Base picture" else "Picture", if (k) d.knob else d.picture, t.kind == Kind.BUTTON, { knob = null }) { id ->
            // Its first own picture is shown as it is.
            drawing { (if (own) it else Drawing(it.picture, it.knob)).let { o -> if (k) o.copy(knob = id) else o.copy(picture = id) } }
            knob = null
        }
        naming -> TextSheet("Label", t.label, { naming = false }) { w -> change { it.copy(label = w.trim()) }; naming = false }
        s == -1 -> ActSheet(t.acts, several = true, { side = null }) { a -> change { it.copy(acts = a) } }
        s != null -> ActSheet(listOf(t.acts[s]), several = false, { side = null }) { a -> change { it.copy(acts = it.acts.mapIndexed { i, old -> if (i == s) a.firstOrNull() ?: 0 else old }) }; side = null }
        else -> Sheet(when (t.kind) { Kind.CROSS -> "D-pad"; Kind.STICK -> "Stick"; else -> "Button" }, onClose, bottom = { PillButton("Copy") { again() }; PillButton("Delete") { remove() } }) {
            if (t.kind == Kind.BUTTON) {
                Line("Action", t.acts.joinToString(" + ") { Names.long(it) }.ifEmpty { "Nothing" }) { side = -1 }
                if (d.picture == 0) Line("Label", t.label.ifEmpty { "Automatic" }) { naming = true }
                Line("Picture", kind(d.picture)) { knob = false }
                if (own) Line("Show button", onOff(!d.bare)) { drawing { it.copy(bare = !it.bare) } }
                Pick("Shape", Item.Shape.entries.map { Option(it.title, it) }, t.shape) { v -> change { it.copy(shape = v) } }
                Line("Stays pressed", onOff(t.stays)) { change { it.copy(stays = !it.stays) } }
            } else {
                Pick("Action", fours.map { Option(it.first, it.second) } + if (fours.none { it.second == t.acts }) listOf(Option("Own", t.acts)) else emptyList(), t.acts) { v -> change { it.copy(acts = v) } }
                listOf("Up", "Right", "Down", "Left").forEachIndexed { i, name -> Line(name, Names.long(t.acts.getOrElse(i) { 0 })) { side = i } }
                if (t.kind == Kind.STICK) { Line("Base picture", kind(d.picture)) { knob = false }; Line("Knob picture", kind(d.knob)) { knob = true } }
            }
            if (own) Line("Tint", onOff(d.tint)) { drawing { it.copy(tint = !it.tint) } }
            Pick("Size", percents(50, 60, 70, 80, 90, 100, 115, 130, 150, 175, 200, 250, 300), (t.scale * 100).toInt()) { v -> change { it.copy(scale = v / 100f) } }
        }
    }
}

private fun kind(picture: Int) = when (picture) { 0 -> "None"; in Layout.OWN -> "Own"; else -> "Built in" }

/** One from the phone, one the user's layouts have already, or with [built] one of the app's. */
@Composable
private fun PictureSheet(e: LayoutEditor, title: String, now: Int, built: Boolean, onClose: () -> Unit, onPick: (Int) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var file by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val own by produceState(emptyList<Picture>()) { value = withContext(Dispatchers.IO) { Picture.all() } }
    fun take(p: Picture) = e.number(p)?.let(onPick) ?: Toast.makeText(context, "This layout has no room for more pictures", Toast.LENGTH_LONG).show()
    if (file) {
        FilePicker("Picture", { file = false }, folder = false, accept = { it.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp", "bmp", "gif", "heic") }) { f ->
            file = false; busy = true
            scope.launch {
                val p = withContext(Dispatchers.IO) { runCatching { Picture.small(f)?.keep() }.getOrNull() }
                busy = false
                if (p != null) take(p) else Toast.makeText(context, "This picture cannot be read", Toast.LENGTH_LONG).show()
            }
        }
        return
    }
    val chosen = e.layout.pictures[now]
    Sheet(title, onClose, scroll = false) {
        if (busy) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); return@Sheet }
        LazyVerticalGrid(GridCells.Adaptive(66.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Line("None", chosen = now == 0) { onPick(0) }
                    Line("From this phone", icon = { Drawn(com.directgames.R.drawable.folder) }) { file = true }
                }
            }
            items(own, key = { it.name }) { p -> Tile(p == chosen, { take(p) }) { rememberPicture(p.file, 160)?.let { Image(it, null, Modifier.fillMaxSize()) } } }
            if (built) items(Drawing.BUILT, key = { it }) { i -> Tile(now == i + 1, { onPick(i + 1) }) { Image(painterResource(Pictures.built[i]), "Picture ${i + 1}", Modifier.fillMaxSize(), colorFilter = ColorFilter.tint(Color(0xFFE6ECF5))) } }
        }
    }
}

@Composable
private fun Tile(chosen: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(Modifier.aspectRatio(1f).choice(shape, 1.06f, onClick = onClick).background(if (chosen) Cyan.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.07f)).border(1.dp, if (chosen) Cyan else Color.White.copy(alpha = 0.12f), shape).padding(9.dp)) { content() }
}

/** What a control does: a key, the mouse or a controller's button; [several] may be pressed together. */
@Composable
private fun ActSheet(now: List<Int>, several: Boolean, onClose: () -> Unit, onPick: (List<Int>) -> Unit) {
    var tab by remember { mutableIntStateOf(now.firstOrNull()?.let { if (Act.isPad(it)) 2 else if (it and Act.MOUSE != 0 || it == Act.TYPE) 1 else 0 } ?: 2) }
    var chosen by remember { mutableStateOf(now) }
    var touched by remember { mutableStateOf(false) }
    Sheet("Action", onClose, scroll = false, tabs = listOf("Keyboard", "Mouse", "Controller"), tab = tab, onTab = { tab = it }, bottom = if (several) ({ PillButton("Done", main = true) { onClose() } }) else null) {
        SheetList {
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
