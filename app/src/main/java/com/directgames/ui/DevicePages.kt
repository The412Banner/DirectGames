package com.directgames.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.directgames.core.DeviceInfo
import com.directgames.core.Settings
import com.directgames.core.Words
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PHONES = "Phone's language"

/** The language the app speaks, by its own name. */
internal fun languageName() = Words.languages[Settings.language] ?: PHONES

/** All languages; the app speaks the chosen one at once. */
@Composable
internal fun LanguageSheet(onClose: () -> Unit) {
    val context = LocalContext.current.applicationContext
    fun choose(l: String) { Settings.language = l; Words.load(context); onClose() }
    Sheet("Language", onClose) {
        val lines = LocalLines.current
        // A controller starts at the language that is spoken now.
        remember { if (lines?.last == null) lines?.used(languageName()) }
        Line(PHONES, chosen = Settings.language !in Words.languages) { choose("") }
        for ((tag, name) in Words.languages) Line(name, chosen = Settings.language == tag) { choose(tag) }
    }
}

/** Everything about the phone. Sideways there is room for two columns. */
@Composable
internal fun DeviceSheet(onClose: () -> Unit) {
    val context = LocalContext.current
    val wide = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }
    val all by produceState<List<DeviceInfo.Section>?>(null) { value = withContext(Dispatchers.IO) { DeviceInfo.collect(context) } }
    Sheet(Build.MODEL, onClose, scroll = false, width = if (wide) 920.dp else 520.dp, part = all == null, action = {
        PillButton("Copy", main = true, enabled = all != null) {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("DirectGames", DeviceInfo.text(all.orEmpty())))
            // Newer Androids say it themselves.
            if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
        }
    }) {
        val shown = all
        if (shown == null) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); return@Sheet }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val step = with(LocalDensity.current) { 150.dp.toPx() }
        var goal by remember { mutableFloatStateOf(0f) }
        // There is nothing to choose in here: up and down move the page until it ends.
        Row(
            Modifier.weight(1f, fill = false).clip(RoundedCornerShape(14.dp)).onKeyEvent { e ->
                val down = e.key == Key.DirectionDown
                if (e.type != KeyEventType.KeyDown || !(down && scroll.canScrollForward || e.key == Key.DirectionUp && scroll.canScrollBackward)) return@onKeyEvent false
                // A held button is faster than one step's movement: each press adds to where it is going.
                goal = ((if (scroll.isScrollInProgress) goal else scroll.value.toFloat()) + if (down) step else -step).coerceIn(0f, scroll.maxValue.toFloat())
                scope.launch { scroll.animateScrollTo(goal.toInt(), tween(140)) }
                true
            }.focusable().verticalScroll(scroll),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) { for (column in columns(shown, if (wide) 2 else 1)) Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { for (s in column) Card(s) } }
    }
}

/** Shares the sections out so that all columns become about equally long; the order stays. */
internal fun columns(all: List<DeviceInfo.Section>, count: Int): List<List<DeviceInfo.Section>> {
    val out = List(count) { ArrayList<DeviceInfo.Section>() }
    val long = IntArray(count)
    for (s in all) { val i = long.indices.minBy { long[it] }; out[i] += s; long[i] += s.rows.size + 2 }
    return out
}

@Composable
private fun Card(s: DeviceInfo.Section) = Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.05f)).padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
    Text(s.title, color = Cyan, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    for ((name, value) in s.rows) Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        // The names of Vulkan's extensions are long, what is said about them is not.
        Text(name, Modifier.weight(if (value.length < 5) 1f else 0.42f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        Text(value, if (value.length < 5) Modifier else Modifier.weight(0.58f), color = Color.White, textAlign = TextAlign.End, style = MaterialTheme.typography.bodyMedium)
    }
}
