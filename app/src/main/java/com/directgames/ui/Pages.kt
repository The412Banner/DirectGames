package com.directgames.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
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
        key(version) { for (t in PartType.entries) Line(t.title, Settings.part(t) ?: RECOMMENDED) { open = t } }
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
            val have = remember { Components.list(t).map { it.name }.toSet() }
            Sheet(from.title, { repo = null }, scroll = false) {
                val list = offers
                when {
                    problem -> Text("No connection", Modifier.padding(12.dp), color = Color.White)
                    list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                    list.isEmpty() -> Text("Nothing for this phone yet", Modifier.padding(12.dp), color = Color.White)
                    else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(list, key = { it.url }) { o -> Line(o.name, if (o.name in have) "Installed" else null) { install(o.name) { Components.download(o) { progress = it } } } }
                    }
                }
            }
        }
        else -> Sheet(t.title, { if (start == null) type = null else onClose() }) {
            Line("📁 From this phone") { local = true }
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
        for (p in parts) Line(p.name, chosen = current == p.name) { onChoose(p.name) }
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

@Composable
fun SettingsPage(activity: MainActivity) {
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableIntStateOf(0) }
    Page {
        key(version) {
            Line("Picture size", Settings.size ?: "$RECOMMENDED (${GameEntry.DEFAULT_SIZE})") { open = 1 }
            Line("Frame limit", limitName(Settings.limit)) { open = 2 }
            Line("Sync", Sync.byId(Settings.sync)?.title ?: "$RECOMMENDED (${Sync.ESYNC.title})") { open = 4 }
            Line("HUD", Hud.name(Settings.hud)) { open = 5 }
            Line("Back up saves after playing", if (Settings.autoBackup) "On" else "Off") { Settings.autoBackup = !Settings.autoBackup; version++ }
            Line("Logs") { open = 3 }
        }
        Text("DirectGames ${activity.packageManager.getPackageInfo(activity.packageName, 0).versionName}  ·  ${Phone.current.shortName}", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    when (open) {
        1 -> Choices("Picture size", listOf<Pair<String, String?>>(RECOMMENDED to null) + GameEntry.SIZES.map { it to it }, Settings.size, { open = 0 }) { Settings.size = it; version++; open = 0 }
        2 -> Choices("Frame limit", limits.map { limitName(it) to it }, Settings.limit, { open = 0 }) { Settings.limit = it; version++; open = 0 }
        4 -> Choices("Sync", syncs, Settings.sync, { open = 0 }) { Settings.sync = it; version++; open = 0 }
        5 -> Choices("HUD", Hud.sizes.map { Hud.name(it) to it }, Settings.hud, { open = 0 }) { Settings.hud = it; version++; open = 0 }
        3 -> Sheet("Logs", { open = 0 }) {
            val logs = remember { Logs.all(activity) }
            if (logs.isEmpty()) Text("No logs yet", Modifier.padding(12.dp), color = Color.White)
            for (l in logs) Line(l.nameWithoutExtension, "Share") { Logs.share(activity, l) }
        }
    }
}

@Composable
fun GameOptions(activity: MainActivity, start: GameEntry, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var game by remember { mutableStateOf(start) }
    var open by remember { mutableStateOf("") }
    fun save(g: GameEntry) { game = g; Library.put(g); open = "" }

    val type = PartType.entries.firstOrNull { it.name == open }
    when {
        type != null -> PartChooser(type, game.parts[type], RECOMMENDED, { open = "" }) { save(game.copy(parts = if (it == null) game.parts - type else game.parts + (type to it))) }
        open == "size" -> Choices("Picture size", listOf<Pair<String, String?>>(RECOMMENDED to null) + GameEntry.SIZES.map { it to it }, game.size, { open = "" }) { save(game.copy(size = it)) }
        open == "limit" -> Choices("Frame limit", listOf<Pair<String, Int?>>(RECOMMENDED to null) + limits.map { limitName(it) to it }, game.limit, { open = "" }) { save(game.copy(limit = it)) }
        open == "sync" -> Choices("Sync", syncs, game.sync, { open = "" }) { save(game.copy(sync = it)) }
        open == "windows" -> WindowsPartsSheet(activity, game, { open = "" }) { g -> game = g; Library.put(g) }
        open == "installer" -> FilePicker("Run installer", { open = "" }, folder = false, accept = { it.extension.lowercase() in setOf("exe", "msi", "bat", "cmd") }, start = File(game.exe).parentFile) { f -> open = ""; onClose(); GameActivity.open(activity, game, f) }
        open == "saves" -> SavesSheet(activity, game, { open = "" }) { g -> game = g; Library.put(g) }
        open == "name" -> TextSheet("Name", game.name, { open = "" }) { if (it.isNotBlank()) save(game.copy(name = it.trim())) else open = "" }
        open == "arguments" -> TextSheet("Start options", game.arguments, { open = "" }) { save(game.copy(arguments = it.trim())) }
        open == "remove" -> {
            var saves by remember { mutableStateOf(false) }
            Sheet("Remove ${game.name}?", { open = "" }, bottom = {
                PillButton("Keep") { open = "" }
                PillButton("Remove", main = true) { Library.remove(game, saves); onClose() }
            }) { Line("Delete its saves too", chosen = saves) { saves = !saves } }
        }
        else -> Sheet(game.name, onClose) {
            Line("Picture size", game.size ?: RECOMMENDED) { open = "size" }
            Line("Frame limit", game.limit?.let(::limitName) ?: RECOMMENDED) { open = "limit" }
            for (t in PartType.entries) Line(t.title, game.parts[t] ?: RECOMMENDED) { open = t.name }
            Line("Sync", Sync.byId(game.sync)?.title ?: RECOMMENDED) { open = "sync" }
            Line("Windows components", game.windowsParts?.let { if (it.isEmpty()) "Wine's own" else "${it.size} on" } ?: RECOMMENDED) { open = "windows" }
            Line("Run installer") { open = "installer" }
            Line("Saves") { open = "saves" }
            Line("Start options", game.arguments.ifEmpty { "None" }) { open = "arguments" }
            Line("Name", game.name) { open = "name" }
            Line("Use recommended") { save(game.copy(size = null, limit = null, parts = emptyMap(), sync = null, windowsParts = null)) }
            Line("Find cover") { scope.launch { withContext(Dispatchers.IO) { Covers.make(game, File(game.exe)) }; Toast.makeText(activity, if (game.cover.isFile) "Cover added" else "No cover found", Toast.LENGTH_SHORT).show() } }
            Line("Remove", warn = true) { open = "remove" }
        }
    }
}

@Composable
private fun TextSheet(title: String, start: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(start) }
    Sheet(title, onClose, bottom = { PillButton("Done", main = true) { onDone(text) } }) {
        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(6.dp), singleLine = true, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onDone(text) }))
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
        key(version) { for (g in games) Line(g.name, Saves.list(g).firstOrNull()?.let { day(it.date) } ?: "None") { files { open = g } } }
    }
    open?.let { g -> SavesSheet(activity, g, { open = null; version++ }) { Library.put(it); open = it; onChange() } }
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
