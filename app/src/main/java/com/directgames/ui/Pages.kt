package com.directgames.ui

import android.widget.Toast
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.*
import com.directgames.play.GameActivity
import com.directgames.play.Hud
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun Page(content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun Heading(text: String) = Text(text, Modifier.padding(start = 6.dp, top = 8.dp), color = Cyan, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)

private const val RECOMMENDED = "Recommended"

@Composable
fun ComponentsPage(activity: MainActivity, files: (() -> Unit) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<PartType?>(null) }
    var adding by remember { mutableStateOf(false) }
    var addType by remember { mutableStateOf<PartType?>(null) }
    Page {
        version.let { for (t in PartType.entries) Line(t.title, Settings.part(t) ?: RECOMMENDED) { open = t } }
        Row(Modifier.padding(top = 8.dp)) { PillButton("Add component", main = true) { files { adding = true } } }
    }
    open?.let { t ->
        PartChooser(t, Settings.part(t), "$RECOMMENDED (${Components.recommended(t)?.name ?: Components.PHONE_DRIVER})", { open = null }, removable = true, onAdd = { open = null; files { addType = t; adding = true } }) {
            Settings.setPart(t, it); version++; open = null
        }
    }
    if (adding) AddComponent(activity, addType, { adding = false; addType = null; version++ })
}

/** Adding a part: first its kind, then where it comes from, then which one. */
@Composable
private fun AddComponent(activity: MainActivity, start: PartType?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var type by remember { mutableStateOf(start) }
    var repo by remember { mutableStateOf<Repo?>(null) }
    var local by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }

    fun install(name: String, work: () -> Part) {
        busy = name; progress = 0f
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            busy = null
            r.onSuccess { Settings.setPart(it.type, it.name) }
            Toast.makeText(activity, r.fold({ "${it.name} added" }, { it.message ?: "That did not work" }), Toast.LENGTH_LONG).show()
            if (r.isSuccess) onClose()
        }
    }

    val t = type
    val from = repo
    val name = busy
    when {
        name != null -> Sheet(name, {}) { LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(16.dp)) }
        t == null -> Sheet("Add component", onClose) { for (k in PartType.entries) Line(k.title) { type = k } }
        local -> FilePicker(t.title, { local = false }, folder = false, accept = { it.extension.lowercase() in setOf("wcp", "zip", "tzst", "zst", "txz", "xz") }) { f ->
            local = false
            install(f.nameWithoutExtension) { f.inputStream().use { i -> Components.install(i, f.nameWithoutExtension, t) { n -> progress = n.toFloat() / f.length().coerceAtLeast(1) } } }
        }
        from != null -> {
            var problem by remember(from) { mutableStateOf(false) }
            val offers by produceState<List<Offer>?>(null, from) {
                value = runCatching { withContext(Dispatchers.IO) { from.offers(t) } }.onFailure { android.util.Log.w("DirectGames", "repo", it); problem = true }.getOrNull()
            }
            val have = remember { Components.list(t) }
            Sheet(from.title, { repo = null }, scroll = false) {
                val list = offers
                when {
                    problem -> Text("No connection", Modifier.padding(12.dp), color = Color.White)
                    list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                    list.isEmpty() -> Text("Nothing for this phone yet", Modifier.padding(12.dp), color = Color.White)
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(list, key = { it.url }) { o -> Line(o.name, have.firstOrNull { it.name == o.name || t == PartType.WINE && Components.sameWine(it.name, o.name) }?.let { if (it.ours) "Built in" else "Added" }) { install(o.name) { Components.download(o) { progress = it } } } }
                    }
                }
            }
        }
        else -> Sheet(t.title, { if (start == null) type = null else onClose() }) {
            Line("From this phone", icon = { Drawn(R.drawable.folder) }) { local = true }
            for (r in Repo.of(t)) Line(r.title) { repo = r }
        }
    }
}

/** Installed parts of one kind. */
@Composable
fun PartChooser(type: PartType, current: String?, none: String, onClose: () -> Unit, removable: Boolean = false, onAdd: (() -> Unit)? = null, onChoose: (String?) -> Unit) {
    var parts by remember { mutableStateOf(Components.list(type)) }
    var remove by remember { mutableStateOf<Part?>(null) }
    remove?.let { p ->
        Sheet("Remove ${p.name}?", { remove = null }, bottom = {
            PillButton("Keep") { remove = null }
            PillButton("Remove", main = true) { Components.remove(p); if (current == p.name) onChoose(null); parts = Components.list(type); remove = null }
        }) {}
        return
    }
    Sheet(type.title, onClose, bottom = if (onAdd != null) ({ PillButton("Add", main = true) { onAdd() } }) else null) {
        Line(none, chosen = current == null) { onChoose(null) }
        if (type == PartType.DRIVER) Line(Components.PHONE_DRIVER, chosen = current == Components.PHONE_DRIVER) { onChoose(Components.PHONE_DRIVER) }
        for (p in parts) Line(p.name, if (p.ours) "Built in" else "Added", chosen = current == p.name) { onChoose(p.name) }
        if (removable && parts.any { !it.ours }) {
            Heading("Remove")
            for (p in parts.filter { !it.ours }) Line(p.name, warn = true) { remove = p }
        }
    }
}

/** A list of fixed choices. */
@Composable
private fun <T> Choices(title: String, items: List<Pair<String, T>>, current: T, onClose: () -> Unit, onChoose: (T) -> Unit) = Sheet(title, onClose) {
    for ((name, value) in items) Line(name, chosen = value == current) { onChoose(value) }
}

private val limits = listOf(0, 30, 40, 60, 90, 120)
private val syncs = listOf<Pair<String, String?>>(RECOMMENDED to null) + Sync.entries.map { it.title to it.id }
private fun limitName(v: Int) = if (v == 0) "Off" else "$v FPS"

private val arts = listOf("3D" to "3d", "Flat" to "flat", "Off" to "off")
/** The refresh rates of the display at its present size. */
private fun rates(activity: MainActivity): List<Float> {
    val d = activity.display ?: return listOf(60f)
    return d.supportedModes.filter { it.physicalWidth == d.mode.physicalWidth && it.physicalHeight == d.mode.physicalHeight }.map { it.refreshRate }
}

fun onOff(v: Boolean) = if (v) "On" else "Off"

@Composable
fun SettingsPage(activity: MainActivity) {
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf("") }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val names = listOf("Picture", "Games", "Art", "About")
    val turn by activity.turn
    var seen by remember { mutableIntStateOf(turn) }
    LaunchedEffect(turn) { if (turn != seen) { tab = Math.floorMod(tab + turn - seen, names.size); seen = turn } }
    val first = remember { FocusRequester() }
    FocusFirst(first, tab)
    Page {
        TabRow(names, tab) { tab = it }
        Column(Modifier.focusRequester(first).focusGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            version.let {
                when (tab) {
                    0 -> {
                        Line("Picture size", Settings.size ?: "$RECOMMENDED (${GameEntry.DEFAULT_SIZE})") { open = "size" }
                        Line("Frame limit", limitName(Settings.limit)) { open = "limit" }
                        Line("HUD", Hud.name(Settings.hud)) { open = "hud" }
                    }
                    1 -> {
                        Line("Sync", Sync.byId(Settings.sync)?.title ?: "$RECOMMENDED (${Sync.ESYNC.title})") { open = "sync" }
                        Line("Back up saves after playing", onOff(Settings.autoBackup)) { Settings.autoBackup = !Settings.autoBackup; version++ }
                    }
                    2 -> {
                        Line("Game art", arts.first { it.second == Settings.art }.first) { open = "art" }
                        Line("Previews", onOff(Settings.previews)) { Settings.previews = !Settings.previews; version++ }
                        if (Settings.previews) {
                            Line("Preview sound", onOff(Settings.previewSound)) { Settings.previewSound = !Settings.previewSound; version++ }
                            Line("Previews on Wi-Fi only", onOff(Settings.previewWifi)) { Settings.previewWifi = !Settings.previewWifi; version++ }
                        }
                    }
                    else -> {
                        Line("Logs") { open = "logs" }
                        Text("DirectGames ${activity.packageManager.getPackageInfo(activity.packageName, 0).versionName}  ·  ${Phone.current.shortName}", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    fun done() { version++; open = "" }
    when (open) {
        "size" -> Choices("Picture size", listOf<Pair<String, String?>>(RECOMMENDED to null) + GameEntry.SIZES.map { it to it }, Settings.size, { open = "" }) { Settings.size = it; done() }
        "limit" -> Choices("Frame limit", limits.map { limitName(it) to it }, Settings.limit, { open = "" }) { Settings.limit = it; done() }
        "sync" -> Choices("Sync", syncs, Settings.sync, { open = "" }) { Settings.sync = it; done() }
        "hud" -> Choices("HUD", Hud.sizes.map { Hud.name(it) to it }, Settings.hud, { open = "" }) { Settings.hud = it; done() }
        "art" -> Choices("Game art", arts, Settings.art, { open = "" }) { Settings.art = it; done() }
        "logs" -> Sheet("Logs", { open = "" }) {
            val logs = remember { Logs.all(activity) }
            if (logs.isEmpty()) Text("No logs yet", Modifier.padding(12.dp), color = Color.White)
            for (l in logs) Line(l.nameWithoutExtension, "Share") { Logs.share(activity, l) }
        }
    }
}

@Composable
fun GameOptions(activity: MainActivity, start: GameEntry, onClose: () -> Unit) {
    var game by remember { mutableStateOf(start) }
    var open by remember { mutableStateOf("") }
    var tab by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    fun keep(how: (GameEntry) -> GameEntry) { Library.change(game.id, how)?.let { game = it } }
    fun save(how: (GameEntry) -> GameEntry) { keep(how); open = "" }

    val type = PartType.entries.firstOrNull { it.name == open }
    val slot = Slot.entries.firstOrNull { it.name == open }
    when {
        type != null -> PartChooser(type, game.parts[type], RECOMMENDED, { open = "" }) { n -> save { it.copy(parts = if (n == null) it.parts - type else it.parts + (type to n)) } }
        slot != null -> ArtChooser(game, slot, { open = "" }) { game = it }
        open == "lookDriver" -> PartChooser(PartType.DRIVER, game.lookDriver, RECOMMENDED, { open = "" }) { n -> save { it.copy(lookDriver = n) } }
        open == "lossless" -> LosslessPicker({ open = "" }) { f ->
            open = ""
            scope.launch {
                val wrong = withContext(Dispatchers.IO) { Lossless.add(f) }
                if (wrong == null) keep { it.copy(look = it.look.copy(made = Look.LSFG)) } else Toast.makeText(activity, wrong, Toast.LENGTH_LONG).show()
            }
        }
        open == "match" -> MatchChooser(game, { open = "" }) { game = it }
        open == "clip" -> ClipChooser(game, { open = "" }) { c -> save { it.copy(clip = c) } }
        open == "size" -> Choices("Picture size", listOf<Pair<String, String?>>(RECOMMENDED to null) + GameEntry.SIZES.map { it to it }, game.size, { open = "" }) { v -> save { it.copy(size = v) } }
        open == "limit" -> Choices("Frame limit", listOf<Pair<String, Int?>>(RECOMMENDED to null) + limits.map { limitName(it) to it }, game.limit, { open = "" }) { v -> save { it.copy(limit = v) } }
        open == "sync" -> Choices("Sync", syncs, game.sync, { open = "" }) { v -> save { it.copy(sync = v) } }
        open == "windows" -> WindowsPartsSheet(activity, game, { open = "" }) { g -> keep { it.copy(windowsParts = g.windowsParts) } }
        open == "installer" -> FilePicker("Run installer", { open = "" }, folder = false, accept = { it.extension.lowercase() in setOf("exe", "msi", "bat", "cmd") }, start = File(game.exe).parentFile) { f -> open = ""; onClose(); GameActivity.open(activity, game, f) }
        open == "saves" -> SavesSheet(activity, game, { open = "" }) { g -> keep { it.copy(saveFolder = g.saveFolder) } }
        open == "name" -> TextSheet("Name", game.name, { open = "" }) { n -> if (n.isNotBlank()) save { it.copy(name = n.trim()) } else open = "" }
        open == "arguments" -> TextSheet("Start options", game.arguments, { open = "" }) { n -> save { it.copy(arguments = n.trim()) } }
        open == "variables" -> TextSheet("Environment variables", game.variables, { open = "" }, lines = 6, example = "NAME=value") { n -> save { it.copy(variables = n.trim()) } }
        open == "remove" -> {
            var saves by remember { mutableStateOf(false) }
            Sheet("Remove ${game.name}?", { open = "" }, bottom = {
                PillButton("Keep") { open = "" }
                PillButton("Remove", main = true) { Library.remove(game, saves); onClose() }
            }) { Line("Delete its saves too", chosen = saves) { saves = !saves } }
        }
        else -> Sheet(game.name, onClose, tabs = listOf("Game", "Picture", "Effects", "System", "Art"), tab = tab, onTab = { tab = it }) {
            fun part(t: PartType) = game.parts[t] ?: RECOMMENDED
            when (tab) {
                0 -> {
                    Line("Saves") { open = "saves" }
                    Line("Name", game.name) { open = "name" }
                    Line("Start options", game.arguments.ifEmpty { "None" }) { open = "arguments" }
                    Line("Run installer") { open = "installer" }
                    Line("Use recommended") { save { it.copy(size = null, limit = null, hz = 0, vsync = 0, shape = 0, graph = false, look = Look(), lookDriver = null, parts = emptyMap(), sync = null, windowsParts = null) } }
                    Line("Remove", warn = true) { open = "remove" }
                }
                1 -> {
                    Line("Picture size", game.size ?: RECOMMENDED) { open = "size" }
                    Line("Frame limit", game.limit?.let(::limitName) ?: RECOMMENDED) { open = "limit" }
                    RefreshLine(game.hz, remember { rates(activity) }) { v -> keep { it.copy(hz = v) } }
                    Line("Vsync", GameEntry.VSYNC[game.vsync]) { keep { it.copy(vsync = (it.vsync + 1) % 3) } }
                    Line("Shape", GameEntry.SHAPES[game.shape]) { keep { it.copy(shape = (it.shape + 1) % 3) } }
                    FrameLines(game.look, { open = "lossless" }) { l -> if (l.made == Look.LSFG && !Lossless.there) open = "lossless" else keep { it.copy(look = l) } }
                    for (t in listOf(PartType.DRIVER, PartType.DXVK, PartType.VKD3D)) Line(t.title, part(t)) { open = t.name }
                }
                2 -> {
                    EffectLines(game.look) { l -> keep { it.copy(look = l) } }
                    Line("Effects driver", game.lookDriver ?: RECOMMENDED) { open = "lookDriver" }
                }
                3 -> {
                    for (t in listOf(PartType.WINE, PartType.FEX)) Line(t.title, part(t)) { open = t.name }
                    Line("Sync", Sync.byId(game.sync)?.title ?: RECOMMENDED) { open = "sync" }
                    Line("Environment variables", Runner.variables(game.variables).size.let { if (it == 0) "None" else "$it" }) { open = "variables" }
                    Line("Windows components", game.windowsParts?.let { if (it.isEmpty()) "Wine's own" else "${it.size} on" } ?: RECOMMENDED) { open = "windows" }
                }
                else -> {
                    Line("Game", game.title ?: "Not found") { open = "match" }
                    for (s in Slot.entries) Line(s.title, if (s in game.ownArt) (if (Artwork.file(game, s).isFile) "Own" else "None") else if (Artwork.file(game, s).isFile) "Automatic" else "Not found") { open = s.name }
                    Line("Preview", when (game.clip) { null -> "Automatic"; "" -> "None"; else -> "Own" }) { open = "clip" }
                }
            }
        }
    }
}

@Composable
private fun TextSheet(title: String, start: String, onClose: () -> Unit, lines: Int = 1, example: String? = null, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    Sheet(title, onClose, bottom = { PillButton("Done", main = true) { onDone(text) } }) {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(6.dp), singleLine = lines == 1, minLines = lines, placeholder = example?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(imeAction = if (lines == 1) ImeAction.Done else ImeAction.Default, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onDone = { onDone(text) }))
    }
}

/** Microsoft's own parts for one game; each is downloaded when it is first switched on. */
@Composable
private fun WindowsPartsSheet(activity: MainActivity, start: GameEntry, onClose: () -> Unit, onChange: (GameEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    var game by remember { mutableStateOf(start) }
    var busy by remember { mutableStateOf<WindowsPart?>(null) }
    var progress by remember { mutableStateOf(0f) }
    // "Recommended" is what the game's own files ask for.
    val found by produceState(emptySet<WindowsPart>()) { value = withContext(Dispatchers.IO) { Runner.windowsParts(start.copy(windowsParts = null)) } }
    Sheet("Windows components", { if (busy == null) onClose() }) {
        Line(RECOMMENDED, chosen = game.windowsParts == null) { if (busy == null) { game = game.copy(windowsParts = null); onChange(game) } }
        for (p in WindowsPart.entries) {
            val now = game.windowsParts ?: found
            val on = p in now
            Line(p.title, if (busy == p) "${(progress * 100).toInt()} %" else if (p.installed) null else "${maxOf(1, (p.bytes + 524_288) / 1_048_576)} MB", chosen = on) {
                if (busy != null) return@Line
                if (on) { game = game.copy(windowsParts = now - p); onChange(game) }
                else {
                    busy = p; progress = 0f
                    scope.launch {
                        val r = runCatching { withContext(Dispatchers.IO) { p.install { progress = it } } }
                        busy = null
                        r.onSuccess { game = game.copy(windowsParts = now + p); onChange(game) }
                            .onFailure { Toast.makeText(activity, it.message ?: "That did not work", Toast.LENGTH_LONG).show() }
                    }
                }
            }
        }
    }
}

private fun day(t: Long) = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(t))

/** All games with the date of their newest backup. */
@Composable
fun SavesPage(activity: MainActivity, games: List<GameEntry>, files: (() -> Unit) -> Unit, onChange: () -> Unit) {
    var open by remember { mutableStateOf<GameEntry?>(null) }
    var version by remember { mutableIntStateOf(0) }
    Page {
        if (games.isEmpty()) Text("No games yet", Modifier.padding(12.dp), color = Color.White)
        version.let { for (g in games) Line(g.name, Saves.list(g).firstOrNull()?.let { day(it.date) } ?: "None") { files { open = g } } }
    }
    open?.let { g -> SavesSheet(activity, g, { open = null; version++ }) { g2 -> Library.change(g.id) { it.copy(saveFolder = g2.saveFolder) }?.let { open = it }; onChange() } }
}

/** Back up, put back, bring in. */
@Composable
fun SavesSheet(activity: MainActivity, game: GameEntry, onClose: () -> Unit, onChange: (GameEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(Saves.list(game)) }
    var ask by remember { mutableStateOf<Saves.Backup?>(null) }
    var mode by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun run(done: String, work: () -> Any?) {
        busy = true
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            busy = false; mode = ""; ask = null
            list = Saves.list(game)
            Toast.makeText(activity, r.fold({ if (it == null) "Nothing to back up yet" else done }, { it.message ?: "That did not work" }), Toast.LENGTH_LONG).show()
        }
    }
    val chosen = ask
    when {
        busy -> Sheet(game.name, {}) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        chosen != null -> Sheet(day(chosen.date), { ask = null }) {
            Line("Restore") { run("Restored") { Saves.restore(game, chosen.file); Unit } }
            Line("Delete", warn = true) { chosen.file.delete(); list = Saves.list(game); ask = null }
        }
        mode == "import" -> FilePicker("Import backup", { mode = "" }, folder = false, accept = { it.extension.equals("zip", true) }) { f -> run("Imported") { Saves.take(game, f) } }
        mode == "folder" -> FilePicker("Extra save folder", { mode = "" }, folder = true, accept = { false }, start = File(game.exe).parentFile) { f -> mode = ""; onChange(game.copy(saveFolder = f.path)) }
        else -> Sheet(game.name, onClose, bottom = { PillButton("Import") { mode = "import" }; PillButton("Back up now", main = true) { run("Backed up") { Saves.backUp(game, automatic = false) } } }) {
            for (b in list) Line(day(b.date), if (b.automatic) "Automatic" else null) { ask = b }
            if (list.isEmpty()) Text("No backups yet", Modifier.padding(12.dp), color = Color.White)
            Line("Extra save folder", game.saveFolder?.let { File(it).name } ?: "None") { if (game.saveFolder == null) mode = "folder" else onChange(game.copy(saveFolder = null)) }
        }
    }
}
