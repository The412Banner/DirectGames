package com.directgames.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.directgames.core.Cores
import com.directgames.core.CpuCores
import com.directgames.core.DeviceInfo
import com.directgames.core.Runner
import com.directgames.core.Variable
import com.directgames.core.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private val TILE = RoundedCornerShape(11.dp)

/** What a line about the cores says. */
fun coresSay(choice: String?, all: List<CpuCores.Core> = CpuCores.read()): String = when (choice) {
    null -> "Automatic"
    Cores.ALL -> "All"
    else -> Cores.list(choice, all).let { l -> if (l.size == all.size) "All" else "${l.size} · ${Cores.says(l)}" }
}

/** The processor of this phone, core by core. [automatic]: what the app would take. */
@Composable
fun CoresSheet(choice: String?, seen: Boolean, automatic: List<Int>, onClose: () -> Unit, onSeen: (Boolean) -> Unit, onPick: (String?) -> Unit) {
    val all = remember { CpuCores.read() }
    var speeds by remember { mutableStateOf(emptyMap<Int, Long>()) }
    LaunchedEffect(Unit) { while (true) { speeds = withContext(Dispatchers.IO) { all.associate { it.index to Cores.now(it.index) } }; delay(1000) } }
    Sheet("Processor cores", onClose) { CoreCards(all, DeviceInfo.chipName(DeviceInfo.model()) ?: DeviceInfo.model(), choice, seen, automatic, speeds, onSeen, onPick) }
}

@Composable
internal fun CoreCards(all: List<CpuCores.Core>, chip: String, choice: String?, seen: Boolean, automatic: List<Int>, speeds: Map<Int, Long>, onSeen: (Boolean) -> Unit, onPick: (String?) -> Unit) {
    val used = if (choice == null) automatic else Cores.list(choice, all)
    val fast = Cores.fast(all)
    // Where no core is slow, all are the fast ones.
    val offers = listOf<Pair<String, String?>>("Automatic" to null, "All" to Cores.ALL) + if (fast.size < all.size) listOf("Fast ones" to Cores.FAST) else emptyList()
    val own = choice != null && offers.none { it.second == choice }
    Text("$chip · ${all.size} cores", Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    TaskTabs(offers.map { it.first } + "Own", if (own) offers.size else offers.indexOfFirst { it.second == choice }) { i -> if (i < offers.size) onPick(offers[i].second) else onPick(used.joinToString(",")) }
    for (c in CpuCores.clusters(all)) Column(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.05f), RoundedCornerShape(14.dp)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(c.tier.label, color = Color.White, fontWeight = FontWeight.SemiBold)
            Name(c.name?.let { "  $it" } ?: "", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            if (c.maxKhz > 0) Name(if (c.minKhz > 0) "${ghz(c.minKhz)} – ${ghz(c.maxKhz)} GHz" else "${ghz(c.maxKhz)} GHz", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
        for (row in c.cores.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            for (n in row) {
                val on = n in used
                Column(
                    Modifier.weight(1f).choice(TILE, 1.03f) {
                        val next = if (on) used - n else (used + n).sorted()
                        // A game needs one at least.
                        if (next.isNotEmpty()) onPick(next.joinToString(","))
                    }.background(if (on) Cyan.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.05f), TILE).border(1.5.dp, if (on) Cyan else Color.White.copy(alpha = 0.08f), TILE).padding(horizontal = 9.dp, vertical = 6.dp),
                ) {
                    Text("Core $n", color = Color.White.copy(alpha = if (on) 1f else 0.45f), fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                    Name(speeds[n]?.takeIf { it > 0 }?.let { "${ghz(it)} GHz" } ?: "–", color = Color.White.copy(alpha = if (on) 0.7f else 0.35f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    // Always there, so that the page keeps its size while cores are tapped.
    Line("Windows sees only these", onOff(seen)) { onSeen(!seen) }
}

private fun ghz(khz: Long) = String.format(Locale.getDefault(), "%.2f", khz / 1e6)

/** Environment variables: what is set, and more to choose from. [text] is what is kept, one NAME=value per line. */
@Composable
fun VariablesSheet(text: String, onClose: () -> Unit, onChange: (String) -> Unit) {
    var now by remember { mutableStateOf(text) }
    var open by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf<Variable?>(null) }
    asked?.let { v -> ExplainSheet(v) { asked = null }; return }
    fun set(id: String, value: String?) { now = Variable.change(now, id, value); onChange(now) }
    when {
        open == "add" -> Sheet("Add", { open = "" }) {
            for (v in Variable.entries) if (v.id !in Runner.variables(now)) Asked({ asked = v }) { Line(v.title, v.id) { open = v.id } }
            Line("Write your own", "NAME=value") { open = "text" }
        }
        open == "text" -> TextSheet("Environment variables", now, { open = "" }, lines = 6, example = "NAME=value") { t -> now = t.trim(); onChange(now); open = "" }
        open.isNotEmpty() -> VariableSheet(open, Runner.variables(now)[open], { open = "" }, { asked = it }) { v -> set(open, v) }
        else -> Sheet("Environment variables", onClose, bottom = { PillButton("Add", main = true) { open = "add" } }) { VariableLines(now, { open = it }, { open = "add" }) { asked = it } }
    }
}

@Composable
internal fun VariableLines(text: String, onOpen: (String) -> Unit, onAdd: () -> Unit, onAsk: (Variable) -> Unit) {
    val set = Runner.variables(text)
    if (set.isEmpty()) Line("None") { onAdd() }
    for ((id, value) in set) {
        val known = Variable.of(id)
        if (known == null) Line(id, value) { onOpen(id) } else Asked({ onAsk(known) }) { Line(known.title, value, id = id) { onOpen(id) } }
    }
}

/** A line with a "?" beside it. */
@Composable
private fun Asked(onAsk: () -> Unit, line: @Composable () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    Box(Modifier.weight(1f)) { line() }
    Ask(onAsk)
}

@Composable
private fun Ask(onAsk: () -> Unit) = Box(Modifier.size(48.dp).choice(RoundedCornerShape(14.dp), onClick = onAsk).background(Color.White.copy(alpha = 0.05f)), contentAlignment = Alignment.Center) {
    Text("?", color = Cyan, fontWeight = FontWeight.Bold)
}

/** What a variable does, in plain words, and what its values mean. */
@Composable
internal fun ExplainSheet(v: Variable, onClose: () -> Unit) = Sheet(v.title, onClose) {
    Text(v.what, Modifier.fillMaxWidth().choice(TILE, 1.01f) {}.padding(horizontal = 8.dp, vertical = 6.dp), color = Color.White)
    for (value in v.values) Variable.meanings[value]?.takeIf { v.several }?.let { means ->
        Column(Modifier.fillMaxWidth().choice(TILE, 1.01f) {}.background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 12.dp, vertical = 7.dp)) {
            Name(value, color = Cyan, style = MaterialTheme.typography.bodySmall, maxLines = 1)
            Text(means, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** One variable: its values to tap, several where they go together. */
@Composable
private fun VariableSheet(id: String, value: String?, onClose: () -> Unit, onAsk: (Variable) -> Unit, onSet: (String?) -> Unit) {
    val known = Variable.of(id)
    var typing by remember { mutableStateOf(false) }
    if (typing) { TextSheet(id, value ?: "", { typing = false }) { typing = false; onSet(it.trim()) }; return }
    Sheet(known?.title ?: id, onClose, action = known?.let { { Ask { onAsk(it) } } }) {
        val on = if (known?.several == true) value.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() } else listOfNotNull(value)
        for (v in (known?.values.orEmpty().toList() + on).distinct()) Line(v, chosen = v in on) {
            if (known?.several != true) onSet(v)
            else onSet((if (v in on) on - v else on + v).joinToString(",").ifEmpty { null })
        }
        Line("Write your own", id) { typing = true }
        if (value != null) Line("Remove", warn = true) { onSet(null); onClose() }
    }
}
