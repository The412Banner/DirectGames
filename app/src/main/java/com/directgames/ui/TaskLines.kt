package com.directgames.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.directgames.core.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

/** The Windows programs that run, kept up to date while they are looked at. */
@Composable
fun TaskLines(read: () -> List<Task>, onEnd: (Task) -> Unit) {
    var tasks by remember { mutableStateOf(emptyList<Task>()) }
    LaunchedEffect(Unit) {
        // How busy a program is shows from the second look on.
        var pause = 400L
        while (true) { tasks = withContext(Dispatchers.IO) { read() }; delay(pause); pause = 1500 }
    }
    TaskList(tasks, onEnd)
}

@Composable
internal fun TaskList(tasks: List<Task>, onEnd: (Task) -> Unit) {
    val picks = LocalPicks.current
    val (own, programs) = tasks.partition { it.own }
    for (t in programs) key(t.pid) {
        val id = "task ${t.pid}"
        val open = picks.open == id
        Line(t.name, t.says(), open = open, id = id) { picks.open = if (open) null else id }
        if (open) Box(Modifier.padding(start = 14.dp)) { Line("End task", warn = true) { picks.open = null; onEnd(t) } }
    }
    // Windows itself: ending one of these would take the game with it.
    if (own.isNotEmpty()) Fold("In the background", "${own.size}") {
        for (t in own) key(t.pid) { Box(Modifier.padding(start = 14.dp)) { Line(t.name, t.says(), id = "task ${t.pid}") {} } }
    }
}

private fun Task.says() = listOfNotNull(busy?.let { "${(it * 100).toInt()} %" }, if (memory < 1000) "$memory MB" else String.format(Locale.getDefault(), "%.1f GB", memory / 1024f)).joinToString(" · ")
