package com.directgames.ui

import android.content.Context
import android.os.storage.StorageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.directgames.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Folders and matching files, starting at the phone's storage and its cards. */
@Composable
fun FilePicker(title: String, onClose: () -> Unit, folder: Boolean, accept: (File) -> Boolean, start: File? = null, onPick: (File) -> Unit) {
    val context = LocalContext.current
    val roots = remember { roots(context) }
    var at by remember { mutableStateOf(start?.takeIf { it.isDirectory }) }
    var list by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(at) {
        val dir = at
        list = if (dir == null) emptyList() else withContext(Dispatchers.IO) {
            dir.listFiles().orEmpty().filter { !it.name.startsWith(".") && (it.isDirectory || !folder && accept(it)) }.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
        }
    }
    fun up() { val d = at; at = if (d == null || roots.any { it.second == d }) null else d.parentFile }
    Sheet(at?.name ?: title, { if (at == null) onClose() else up() }, scroll = false, bottom = { val d = at; if (folder && d != null) PillButton("Use this folder", main = true) { onPick(d) } }) {
        LazyColumn(Modifier.heightIn(min = 200.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (at == null) items(roots) { (name, dir) -> Line(name) { at = dir } }
            else {
                item { Line("↑ Back") { up() } }
                items(list, key = { it.path }) { f -> Line(if (f.isDirectory) "📁 ${f.name}" else f.name) { if (f.isDirectory) at = f else onPick(f) } }
            }
        }
    }
}

fun roots(context: Context): List<Pair<String, File>> =
    context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { v -> v.directory?.let { v.getDescription(context) to it } }

@Composable
fun AddGame(onClose: () -> Unit, onAdded: () -> Unit) {
    val scope = rememberCoroutineScope()
    var mode by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<List<GameFinder.Found>?>(null) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }

    fun add(list: List<GameFinder.Found>) {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) {
                val added = list.map { it to Library.add(it.exe, it.name) }
                withContext(Dispatchers.Main) { onAdded() }
                for ((f, g) in added) if (g.picture() == null) { Covers.make(g, f.exe); withContext(Dispatchers.Main) { onAdded() } }
            }
            onClose()
        }
    }

    val results = found
    when {
        busy -> Sheet("Adding", {}) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        results != null -> Sheet(if (results.isEmpty()) "No games found" else "${results.size} found", { found = null }, bottom = {
            if (chosen.isNotEmpty()) PillButton("Add ${chosen.size}", main = true) { add(results.filter { it.exe.path in chosen }) }
        }) {
            for (f in results) Line(f.name, f.exe.name, chosen = f.exe.path in chosen) { chosen = if (f.exe.path in chosen) chosen - f.exe.path else chosen + f.exe.path }
        }
        mode == 1 -> FilePicker("Games folder", { mode = 0 }, folder = true, accept = { false }) { dir ->
            scope.launch {
                val have = withContext(Dispatchers.IO) { Library.load().map { it.exe }.toSet() }
                val r = withContext(Dispatchers.IO) { GameFinder.find(dir) }.filter { it.exe.path !in have }
                chosen = r.map { it.exe.path }.toSet()
                found = r
            }
        }
        mode == 2 -> FilePicker("Game .exe", { mode = 0 }, folder = false, accept = { it.extension.equals("exe", true) }) { exe ->
            val name = ExeInfo.read(exe)?.product?.takeIf { it.length in 3..60 } ?: exe.parentFile?.name?.takeIf { it.length > 2 } ?: exe.nameWithoutExtension
            add(listOf(GameFinder.Found(name, exe)))
        }
        else -> Sheet("Add game", onClose) {
            Line("📁 Games folder") { mode = 1 }
            Line("🎮 Game .exe") { mode = 2 }
        }
    }
}
