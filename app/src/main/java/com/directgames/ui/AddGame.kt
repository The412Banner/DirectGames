package com.directgames.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.directgames.R
import com.directgames.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun AddGame(onClose: () -> Unit, onAdded: () -> Unit) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var mode by remember { mutableIntStateOf(0) }
    var found by remember { mutableStateOf<List<GameFinder.Found>?>(null) }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var busy by remember { mutableStateOf(false) }

    fun add(list: List<GameFinder.Found>) {
        busy = true
        scope.launch {
            withContext(Dispatchers.IO) {
                for (f in list) Library.add(f.exe, f.name)
                withContext(Dispatchers.Main) { onAdded() }
                withContext(Dispatchers.Main) { onClose() }
            }
        }
    }

    val results = found
    when {
        busy -> Sheet("Adding", {}) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) }
        results != null -> Sheet(if (results.isEmpty()) "No games found" else "${results.size} found", { found = null }, bottom = {
            if (chosen.isNotEmpty()) PillButton("Add ${chosen.size}", main = true) { add(results.filter { it.exe.path in chosen }) }
        }) {
            for (f in results) Line(f.name, f.exe.name, chosen = f.exe.path in chosen, icon = { ProgramIcon(f.exe) }) { chosen = if (f.exe.path in chosen) chosen - f.exe.path else chosen + f.exe.path }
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
            busy = true
            scope.launch {
                val name = withContext(Dispatchers.IO) { runCatching { GameNames.known(exe, ExeInfo.read(exe)?.product).names.firstOrNull() }.getOrNull() }
                add(listOf(GameFinder.Found(name ?: exe.nameWithoutExtension, exe)))
            }
        }
        mode == 3 -> AndroidPicker({ mode = 0 }) { list ->
            busy = true
            scope.launch {
                withContext(Dispatchers.IO) { for (a in list) AndroidGames.add(context, a) }
                onAdded(); onClose()
            }
        }
        else -> Sheet("Add game", onClose) {
            Line("Games folder", icon = { Drawn(R.drawable.folder) }) { mode = 1 }
            Line("Game .exe", icon = { Drawn(R.drawable.program) }) { mode = 2 }
            Line("Android game", icon = { Drawn(R.drawable.android_game) }) { mode = 3 }
        }
    }
}

/** The apps on this phone: what calls itself a game first, everything else in the second tab. */
@Composable
private fun AndroidPicker(onClose: () -> Unit, onAdd: (List<AndroidGames.App>) -> Unit) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableStateOf(setOf<AndroidGames.App>()) }
    val apps by produceState<List<AndroidGames.App>?>(null) {
        value = withContext(Dispatchers.IO) {
            val have = Library.load().mapNotNull { it.app }.toSet()
            AndroidGames.all(context).filter { it.id !in have }
        }
    }
    Sheet("Android game", onClose, scroll = false, tabs = listOf("Games", "All apps"), tab = tab, onTab = { tab = it }, bottom = {
        if (chosen.isNotEmpty()) PillButton("Add ${chosen.size}", main = true) { onAdd(chosen.toList()) }
    }) {
        val list = apps?.filter { tab == 1 || it.game }
        when {
            list == null -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
            list.isEmpty() -> Text(if (tab == 0) "No games found" else "No apps found", Modifier.padding(12.dp), color = androidx.compose.ui.graphics.Color.White)
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(list, key = { it.id }) { a -> Line(a.name, chosen = a in chosen, icon = { AppIcon(a.id) }) { chosen = if (a in chosen) chosen - a else chosen + a } }
            }
        }
    }
}

@Composable
private fun AppIcon(id: String) {
    val context = LocalContext.current
    val picture by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, id) { value = withContext(Dispatchers.IO) { AndroidGames.icon(context, id, 96)?.asImageBitmap() } }
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) { picture?.let { Image(it, null, Modifier.fillMaxSize()) } }
}
