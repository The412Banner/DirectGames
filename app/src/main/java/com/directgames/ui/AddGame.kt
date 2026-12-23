package com.directgames.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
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
        else -> Sheet("Add game", onClose) {
            Line("Games folder", icon = { Drawn(R.drawable.folder) }) { mode = 1 }
            Line("Game .exe", icon = { Drawn(R.drawable.program) }) { mode = 2 }
        }
    }
}
