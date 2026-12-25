package com.directgames.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.directgames.core.Runner
import com.directgames.core.Task
import com.directgames.core.WindowsDesktop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/** The Windows programs that run, kept up to date while they are looked at. [folder]: where the search for a program begins. */
@Composable
fun TaskLines(folder: File?, read: () -> List<Task>, onEnd: (Task) -> Unit, onStart: (List<String>) -> Unit) {
    var tasks by remember { mutableStateOf(emptyList<Task>()) }
    LaunchedEffect(Unit) {
        // How busy a program is shows from the second look on.
        var pause = 400L
        while (true) { tasks = withContext(Dispatchers.IO) { read() }; delay(pause); pause = 1500 }
    }
    var ask by remember { mutableStateOf("") }
    when (ask) {
        "file" -> FilePicker("New task", { ask = "" }, folder = false, accept = Runner::runs, start = folder) { f -> ask = ""; onStart(Runner.command(f)) }
        "command" -> TextSheet("Enter a command", "", { ask = "" }, example = "notepad.exe") { t -> ask = ""; Runner.split(t).ifEmpty { null }?.let(onStart) }
    }
    TaskList(tasks, onEnd, { ask = it }, onStart)
}

@Composable
internal fun TaskList(tasks: List<Task>, onEnd: (Task) -> Unit, onAsk: (String) -> Unit, onStart: (List<String>) -> Unit) {
    val picks = LocalPicks.current
    @Composable fun line(t: Task, inset: Int) = key(t.pid) {
        val id = "task ${t.pid}"
        val open = picks.open == id
        Box(Modifier.padding(start = inset.dp)) { Line(t.name, t.says(), open = open, id = id) { picks.open = if (open) null else id } }
        if (open) Box(Modifier.padding(start = (inset + 14).dp)) { Line("End task", warn = true) { picks.open = null; onEnd(t) } }
    }
    val (own, programs) = tasks.partition { it.own }
    val open = picks.open == "New task"
    Line("New task", open = open) { picks.open = if (open) null else "New task" }
    if (open) {
        @Composable fun choice(title: String, does: () -> Unit) = Box(Modifier.padding(start = 14.dp)) { Line(title) { picks.open = null; does() } }
        choice("Choose a file") { onAsk("file") }
        choice("Enter a command") { onAsk("command") }
        for ((title, program) in WindowsDesktop.tools) choice(title) { onStart(listOf(program)) }
    }
    for (t in programs) line(t, 0)
    if (own.isNotEmpty()) Fold("In the background", "${own.size}") { for (t in own) line(t, 14) }
}

private fun Task.says() = listOfNotNull(
    busy?.let { String.format(Locale.getDefault(), if (it < 0.1f) "%.1f %%" else "%.0f %%", it * 100) },
    if (memory < 1000) "$memory MB" else String.format(Locale.getDefault(), "%.1f GB", memory / 1024f),
).joinToString(" · ")
