package com.directgames.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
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
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf<PartType?>(null) }
    var importing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(0f) }

    fun install(name: String, work: suspend () -> Part) {
        busy = name; progress = 0f
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            busy = null; version++
            r.onSuccess { Settings.setPart(it.type, it.name); version++ }
            Toast.makeText(activity, r.fold({ "${it.name} added" }, { it.message ?: "That did not work" }), Toast.LENGTH_LONG).show()
        }
    }

    Page {
        key(version) {
            for (t in PartType.entries) {
                val general = Settings.part(t)
                Line(t.title, general ?: RECOMMENDED) { open = t }
            }
        }
        Row(Modifier.padding(top = 8.dp)) { PillButton("Import file", main = true) { files { importing = true } } }
    }

    open?.let { t ->
        PartChooser(t, Settings.part(t), "$RECOMMENDED (${Components.recommended(t)?.name ?: Components.PHONE_DRIVER})", { open = null }, removable = true, onDownload = { offer ->
            open = null
            install(offer.name) { Components.download(offer) { progress = it } }
        }) { Settings.setPart(t, it); version++; open = null }
    }
    if (importing) FilePicker("Import file", { importing = false }, folder = false, accept = { it.extension.lowercase() in setOf("wcp", "zip", "tzst", "zst", "txz", "xz") }) { f ->
        importing = false
        install(f.nameWithoutExtension) { f.inputStream().use { Components.install(it, f.nameWithoutExtension) { n -> progress = n.toFloat() / f.length().coerceAtLeast(1) } } }
    }
    busy?.let { Sheet(it, {}) { LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(16.dp)) } }
}

/** Installed parts of one kind, and what the community offers. */
@Composable
fun PartChooser(type: PartType, current: String?, none: String, onClose: () -> Unit, removable: Boolean = false, onDownload: ((Offer) -> Unit)? = null, onChoose: (String?) -> Unit) {
    var parts by remember { mutableStateOf(Components.list(type)) }
    var offers by remember { mutableStateOf<List<Offer>?>(null) }
    var more by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    var remove by remember { mutableStateOf<Part?>(null) }
    LaunchedEffect(more) {
        if (more && offers == null) runCatching { withContext(Dispatchers.IO) { Components.catalog() } }.onSuccess { offers = it.filter { o -> o.type == type } }.onFailure { problem = true }
    }
    remove?.let { p ->
        Sheet("Remove ${p.name}?", { remove = null }, bottom = {
            PillButton("Keep") { remove = null }
            PillButton("Remove", main = true) { Components.remove(p); if (current == p.name) onChoose(null); parts = Components.list(type); remove = null }
        }) {}
        return
    }
    if (more) {
        Sheet("Download", { more = false }) {
            val list = offers
            when {
                problem -> Text("No connection", Modifier.padding(12.dp), color = Color.White)
                list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                else -> for (o in list) {
                    val have = parts.any { it.name == o.name }
                    Line(o.name, if (have) "Installed" else null) { if (!have) onDownload?.invoke(o) }
                }
            }
        }
        return
    }
    Sheet(type.title, onClose, bottom = if (onDownload != null) ({ PillButton("Download more", main = true) { more = true } }) else null) {
        Line(none, chosen = current == null) { onChoose(null) }
        if (type == PartType.DRIVER) Line(Components.PHONE_DRIVER, chosen = current == Components.PHONE_DRIVER) { onChoose(Components.PHONE_DRIVER) }
        for (p in parts) Line(p.name, chosen = current == p.name, onLong = if (removable && !p.ours) ({ remove = p }) else null) { onChoose(p.name) }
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
private fun limitName(v: Int) = if (v == 0) "Off" else "$v FPS"

@Composable
fun SettingsPage(activity: MainActivity) {
    var version by remember { mutableIntStateOf(0) }
    var open by remember { mutableIntStateOf(0) }
    Page {
        key(version) {
            Line("Picture size", Settings.size ?: "$RECOMMENDED (${GameEntry.DEFAULT_SIZE})") { open = 1 }
            Line("Frame limit", limitName(Settings.limit)) { open = 2 }
            Line("Show FPS", if (Settings.showFps) "On" else "Off") { Settings.showFps = !Settings.showFps; version++ }
            Line("Logs") { open = 3 }
        }
        Text("DirectGames ${activity.packageManager.getPackageInfo(activity.packageName, 0).versionName}  ·  ${Phone.current.shortName}", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
    when (open) {
        1 -> Choices("Picture size", listOf<Pair<String, String?>>(RECOMMENDED to null) + GameEntry.SIZES.map { it to it }, Settings.size, { open = 0 }) { Settings.size = it; version++; open = 0 }
        2 -> Choices("Frame limit", limits.map { limitName(it) to it }, Settings.limit, { open = 0 }) { Settings.limit = it; version++; open = 0 }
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
            Line("Start options", game.arguments.ifEmpty { "None" }) { open = "arguments" }
            Line("Name", game.name) { open = "name" }
            Line("Use recommended") { save(game.copy(size = null, limit = null, parts = emptyMap())) }
            Line("Find cover") { scope.launch { withContext(Dispatchers.IO) { Covers.make(game, File(game.exe)) }; Toast.makeText(activity, if (game.cover.isFile) "Cover added" else "No cover found", Toast.LENGTH_SHORT).show() } }
            Line("Back up saves") {
                scope.launch {
                    val to = File(android.os.Environment.getExternalStorageDirectory(), "DirectGames/Saves/${game.name.replace(Regex("[^A-Za-z0-9 ._-]"), "")}")
                    val ok = runCatching { withContext(Dispatchers.IO) { require(WindowsFolder.saves(game).isDirectory); WindowsFolder.saves(game).walk().filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }.forEach { it.copyTo(File(to, it.relativeTo(WindowsFolder.saves(game)).path), overwrite = true) } } }
                    Toast.makeText(activity, if (ok.isSuccess) "Saved to ${to.path}" else "Nothing to back up", Toast.LENGTH_LONG).show()
                }
            }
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
