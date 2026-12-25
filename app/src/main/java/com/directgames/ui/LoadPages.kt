package com.directgames.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.directgames.core.Load
import com.directgames.core.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private val CARD = RoundedCornerShape(14.dp)
private val soft = Color.White.copy(alpha = 0.05f)

/** The pages of the menu's Tasks tab. */
@Composable
fun TaskTabs(names: List<String>, now: Int, onPick: (Int) -> Unit) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    names.forEachIndexed { i, n ->
        Box(
            Modifier.weight(1f).choice(CARD, 1.02f) { onPick(i) }.background(if (i == now) Cyan.copy(alpha = 0.2f) else soft).heightIn(min = 40.dp).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) { Text(n, color = Color.White.copy(alpha = if (i == now) 1f else 0.7f), fontWeight = if (i == now) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) }
    }
}

/** How busy the phone is, kept up to date while it is looked at. */
@Composable
fun LoadPage(cores: String, used: List<Int>?, onCores: () -> Unit, read: () -> Load) {
    var load by remember { mutableStateOf<Load?>(null) }
    LaunchedEffect(Unit) {
        // How busy a core is shows from the second look on.
        var pause = 400L
        while (true) { load = withContext(Dispatchers.IO) { read() }; delay(pause); pause = 1200 }
    }
    load?.let { LoadCards(it, used, cores, onCores) }
}

@Composable
internal fun LoadCards(l: Load, used: List<Int>? = null, cores: String = "All", onCores: () -> Unit = {}) {
    Card("Processor", listOfNotNull(if (used != null) Words.of("${used.size} of ${l.cores.size}") else Words.of("${l.cores.size} cores"), l.heat?.let { "$it °C" }).joinToString(" · "), l.busy) {
        for (row in l.cores.withIndex().chunked(4)) Row(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            for ((n, c) in row) Column(Modifier.weight(1f).alpha(if (used == null || n in used) 1f else 0.35f).clip(RoundedCornerShape(10.dp)).background(soft).padding(horizontal = 8.dp, vertical = 5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val small = MaterialTheme.typography.labelSmall
                    Name("$n", Modifier.weight(1f), color = Color.White.copy(alpha = 0.55f), style = small, maxLines = 1)
                    Name(c.busy?.let { percent(it) } ?: "–", color = Color.White, fontWeight = FontWeight.Bold, style = small, maxLines = 1)
                }
                Bar(c.busy ?: 0f, 4.dp, Modifier.padding(top = 4.dp, bottom = 3.dp))
                Name(if (c.mhz > 0) String.format(Locale.getDefault(), "%.2f GHz", c.mhz / 1000f) else "–", color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Line("Processor cores", cores) { onCores() }
    Card(l.chip, listOfNotNull(l.chipMhz?.let { "$it MHz" }, l.chipHeat?.let { "$it °C" }).joinToString(" · "), l.chipBusy, bar = true)
    Card("Memory", "${Words.of("Game")} ${gb(l.game)} · ${gb(l.used)} / ${gb(l.total)} GB", if (l.total > 0) l.used.toFloat() / l.total else null, bar = true)
}

@Composable
private fun Card(title: String, says: String, busy: Float?, bar: Boolean = false, more: @Composable () -> Unit = {}) =
    Column(Modifier.fillMaxWidth().choice(CARD, 1.01f) {}.background(soft).padding(horizontal = 14.dp, vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Name(says, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Name(busy?.let { percent(it) } ?: "–", color = Cyan, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
        if (bar) Bar(busy ?: 0f, 6.dp, Modifier.padding(top = 8.dp, bottom = 2.dp))
        more()
    }

@Composable
private fun Bar(part: Float, height: Dp, modifier: Modifier) = Box(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.1f))) {
    Box(Modifier.fillMaxWidth(part.coerceIn(0f, 1f)).fillMaxHeight().clip(RoundedCornerShape(50)).background(Brush.horizontalGradient(if (part > 0.8f) listOf(Color(0xFFF59E0B), Color(0xFFEF4444)) else listOf(Cyan, Indigo))))
}

private fun percent(part: Float) = "${(part * 100).toInt()} %"
private fun gb(mb: Long) = String.format(Locale.getDefault(), "%.1f", mb / 1024f)

/** What the game runs with. Each is a line of its own to the list, which stops at whole lines. */
@Composable
fun FactLines(facts: List<Pair<String, String>>) {
    for ((title, value) in facts) Row(
        Modifier.fillMaxWidth().choice(CARD, 1.01f) {}.background(soft).heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(title, color = Color.White, maxLines = 1)
        Text(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}
