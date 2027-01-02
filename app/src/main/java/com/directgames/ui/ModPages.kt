package com.directgames.ui

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.core.GameEntry
import com.directgames.core.Mods
import com.directgames.core.Nexus
import com.directgames.core.NexusGet
import com.directgames.core.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Beside "Mods" in a game's options. */
@Composable
internal fun modsSay(game: GameEntry): String {
    val n by produceState<Pair<Int, Boolean>?>(null, game.exe) { value = withContext(Dispatchers.IO) { runCatching { Mods.program(File(game.exe)).let { Mods.count(it) to Mods.used(it) } }.getOrDefault(0 to false) } }
    val (count, used) = n ?: return ""
    return if (count == 0) "None" else if (!used) "Off" else Words.of("{#} found", "$count")
}

private class ModsSeen(val loose: List<Mods.Switch>, val added: List<Mods.Added>, val used: Boolean)

/** Every mod with a switch, and beside it what Nexus Mods has for the game. [files]: asks for access to the storage first. [keep] changes the game. */
@Composable
internal fun ModsSheet(activity: MainActivity, game: GameEntry, onClose: () -> Unit, files: (() -> Unit) -> Unit, keep: ((GameEntry) -> GameEntry) -> Unit) {
    // The one the mods lie beside; known once the page has looked.
    var exe by remember(game.exe) { mutableStateOf(File(game.exe)) }
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    var seen by remember { mutableStateOf<ModsSeen?>(null) }
    LaunchedEffect(version) { exe = withContext(Dispatchers.IO) { Mods.program(File(game.exe)) }; seen = withContext(Dispatchers.IO) { Nexus.load(activity); val a = runCatching { Mods.added(exe) }.getOrDefault(emptyList()); ModsSeen(runCatching { Mods.loose(exe) }.getOrDefault(emptyList()), a, runCatching { Mods.used(exe) }.getOrDefault(false)) } }
    var busy by remember { mutableStateOf<String?>(null) }
    var part by remember { mutableStateOf<Float?>(null) }
    val stop = remember { java.util.concurrent.atomic.AtomicBoolean() }
    DisposableEffect(Unit) { onDispose { stop.set(true) } }
    var picking by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<Mods.Added?>(null) }
    var out by remember { mutableStateOf<Mods.Added?>(null) }
    val look = remember { NexusLook() }
    fun run(title: String?, done: () -> Unit = {}, what: () -> Unit) {
        if (busy != null) return
        // Switches take no time, so nothing is shown for them, and another one may be used meanwhile.
        if (title != null) { busy = title; part = null; stop.set(false) }
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching(what) }
            if (title != null) { busy = null; part = null }
            version++
            r.onSuccess { done() }.onFailure { if (title == null || !stop.get()) Toast.makeText(activity, Words.of(it.message ?: "That did not work"), Toast.LENGTH_LONG).show() }
        }
    }
    // What is newer at Nexus Mods, asked once.
    val newer = remember { mutableStateMapOf<Int, Pair<Nexus.Mod, Nexus.Pack>?>() }
    LaunchedEffect(seen) { for (a in seen?.added.orEmpty()) { val f = a.nexus?.optInt("file") ?: continue; if (f !in newer) newer[f] = withContext(Dispatchers.IO) { runCatching { Nexus.newer(a) }.getOrNull() } } }
    fun newer(a: Mods.Added) = a.nexus?.let { newer[it.optInt("file")] }

    var searching by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var signing by remember { mutableStateOf(false) }
    // A file that was chosen: who does not pay gets it over the site's button.
    var want by remember { mutableStateOf<Triple<Nexus.Game, Nexus.Mod, Nexus.Pack>?>(null) }
    var old by remember { mutableStateOf<Mods.Added?>(null) }
    // The same for everybody who loads with the phone's browser; still waited for if the app was ended meanwhile.
    var getting by remember { mutableStateOf<NexusGet.Wait?>(null) }
    LaunchedEffect(Unit) { if (!Nexus.full) getting = withContext(Dispatchers.IO) { NexusGet.left(game.id) } }
    /** The new mod is seen in the list. */
    fun there() { tab = 0; look.mod = null }
    fun get(g: Nexus.Game, m: Nexus.Mod, p: Nexus.Pack, others: List<Nexus.Pack>, before: Mods.Added?) = files {
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { NexusGet.begin(game.id, g, m, p, others, before?.home?.name) } }.onSuccess { getting = it; if (withContext(Dispatchers.IO) { NexusGet.find(it)?.whole } != true) browse(activity, NexusGet.page(it)) }
                .onFailure { Toast.makeText(activity, Words.of(it.message ?: "That did not work"), Toast.LENGTH_LONG).show() }
        }
    }
    fun install(w: Triple<Nexus.Game, Nexus.Mod, Nexus.Pack>, l: Nexus.Link) {
        val (g, m, p) = w; val before = old
        want = null; old = null
        run(m.name, ::there) {
            val pack = if (l.file == p.id) p else Nexus.page(g, m.id).files.firstOrNull { it.id == l.file } ?: p
            Nexus.install(exe, g, m, pack, l, before, { stop.get() }) { part = it }
        }
    }
    val going = busy
    val leaving = out
    val shown = open
    val wanted = want
    when {
        going != null -> Sheet(going, {}, bottom = { if ((part ?: 1f) < 1f) PillButton("Stop") { stop.set(true) } }) { val p = part; if (p != null && p < 1f) LinearProgressIndicator({ p }, Modifier.fillMaxWidth().padding(16.dp)) else LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        getting != null -> getting!!.let { w -> NexusGetSheet(activity, w, { getting = null; NexusGet.end() }) { f, p ->
            getting = null
            run(w.name, ::there) { NexusGet.end(); Nexus.put(exe, w.g, w.mod, w.name, p, f, Mods.added(exe).firstOrNull { it.home.name == w.old }) }
        } }
        picking -> FilePicker("Add a mod", { picking = false }, folder = false, accept = Mods::fits) { f -> picking = false; run("Adding the mod") { Mods.add(exe, f) } }
        leaving != null -> Sheet(Words.of("Remove {}?", leaving.name), { out = null }, bottom = {
            PillButton("Keep") { out = null }
            PillButton("Remove", main = true) { out = null; run("Removing the mod") { Mods.remove(exe, leaving) } }
        }) { if (leaving.had.isNotEmpty() && leaving.on) Text("The game's own files come back.", Modifier.padding(12.dp), color = Color.White) }
        shown != null -> Sheet(shown.name, { open = null }) {
            Line("Use this mod", if (shown.on) "On" else "Off", chosen = shown.on) { open = null; run(null) { Mods.turn(exe, shown, !shown.on) } }
            newer(shown)?.let { (m, p) -> Line("Update", p.version) {
                open = null
                val g = Nexus.Game(shown.nexus!!.getInt("id"), shown.nexus.getString("game"), "")
                if (Nexus.full) { old = shown; want = Triple(g, m, p) } else get(g, m, p, emptyList(), shown)
            } }
            Line("Remove", warn = true) { open = null; out = shown }
        }
        signing || wanted != null && !Nexus.signedIn -> NexusSignIn(activity, { signing = false; want = null; old = null }) { signing = false }
        wanted != null && Nexus.pays -> { LaunchedEffect(wanted) { install(wanted, Nexus.Link(wanted.first.domain, wanted.second.id, wanted.third.id, null, null)) } }
        wanted != null -> NexusButtonSheet(wanted.first, wanted.second, wanted.third, { want = null; old = null }) { l -> install(wanted, l) }
        searching -> TextSheet("Search", look.search, { searching = false }) { look.search = it.trim(); searching = false }
        choosing -> NexusGameSheet(game.title ?: game.name, { choosing = false }) { g -> choosing = false; keep { it.copy(nexus = "$g") }; look.game = g; look.known = true }
        look.mod != null && look.game != null -> NexusModSheet(look.game!!, look.mod!!, seen?.added.orEmpty(), { look.mod = null }, { look.mod = it }) { p, all -> if (Nexus.full) { old = null; want = Triple(look.game!!, look.mod!!, p) } else get(look.game!!, look.mod!!, p, all, null) }
        else -> Sheet("Mods", onClose, tabs = listOf("Installed", Nexus.TITLE), tab = tab, onTab = { tab = it }, part = seen != null, width = 640.dp, bottom = if (tab == 0) ({ PillButton("Add", main = true) { files { picking = true } } }) else null) {
            val s = seen ?: return@Sheet
            if (tab == 1) { NexusLines(look, game, s.added, { searching = true }, { choosing = true }); return@Sheet }
            if (s.loose.isNotEmpty() || s.added.isNotEmpty()) {
                Line("Use mods", if (s.used) "On" else "Off") { run(null) { Mods.turnAll(exe, !s.used) } }
                for (a in s.added) Line(a.name, if (newer(a) != null) "Update" else if (a.on) "On" else "Off", chosen = a.on, id = "${a.files.hashCode()} ${a.name}", tint = if (newer(a) != null) Cyan else null) { open = a }
                for (x in s.loose) Line(x.name, if (x.on) "On" else "Off", chosen = x.on, id = x.file.path) { run(null) { Mods.turn(x, !x.on) } }
            } else {
                Text("No mods found", Modifier.padding(start = 12.dp, top = 12.dp), color = Color.White)
                Text("Put their files into the game's folder, or tap Add.", Modifier.padding(horizontal = 12.dp), color = Color.White)
                Name(place(activity, exe.parentFile), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** A folder as people know it: the storage's name and what follows. */
private fun place(activity: MainActivity, dir: File?): String {
    val d = dir ?: return ""
    val s = storages(activity).filter { d.path == it.dir.path || d.path.startsWith(it.dir.path + "/") }.maxByOrNull { it.dir.path.length } ?: return d.path
    return (listOf(Words.of(s.name)) + d.path.removePrefix(s.dir.path).split('/').filter { it.isNotEmpty() }).joinToString(" / ")
}
