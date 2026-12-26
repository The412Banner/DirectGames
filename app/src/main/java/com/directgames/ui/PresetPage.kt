package com.directgames.ui

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.directgames.core.Knob
import com.directgames.core.Logs
import com.directgames.core.OwnPresets
import com.directgames.core.PresetFiles
import com.directgames.core.Presets
import com.directgames.core.Words

/** One of the user's own presets. Nothing counts before it is saved. [kept]: it was saved before. */
@Composable
internal fun PresetSheet(start: OwnPresets.Own, kept: Boolean, onClose: () -> Unit, onRemove: () -> Unit, onSave: (OwnPresets.Own) -> Unit) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(start.title) }
    var from by remember { mutableStateOf(start.from) }
    var values by remember { mutableStateOf(start.environment) }
    var open by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf<Knob?>(null) }
    asked?.let { k -> KnobSheet(k) { asked = null }; return }
    when (open) {
        "name" -> { TextSheet("Name", name, { open = "" }) { t -> t.trim().take(40).ifEmpty { null }?.let { name = it }; open = "" }; return }
        "remove" -> {
            Sheet(Words.of("Remove {}", name) + "?", { open = "" }, bottom = { PillButton("Remove", main = true, onClick = onRemove) }) {}
            return
        }
    }
    val knobs = Knob.of(start.engine)
    @Composable fun line(k: Knob) = KnobLine(k, k.of(values), { asked = k }) { values = values + (k.id to it) }
    Sheet("Your preset", onClose, bottom = {
        if (kept) PillButton("Remove") { open = "remove" }
        PillButton("Share") { share(context, OwnPresets.Own(start.id, name, values, start.engine, from)) }
        PillButton("Save", main = true) { onSave(OwnPresets.Own(start.id, name, values, start.engine, from)) }
    }) {
        Line("Name", name) { open = "name" }
        // Another start takes all its values with it.
        Pick("Starts from", Presets.all(start.engine).map { Option(it.title, it.id) }, from) { id -> from = id; values = Presets.all(start.engine).first { it.id == id }.environment }
        for (k in knobs) if (k.first) line(k)
        Fold("More", "", inset = false) { for (k in knobs) if (!k.first) line(k) }
    }
}

/** As a file other apps read too; it also stays on the phone. */
private fun share(c: Context, p: OwnPresets.Own) {
    val ok = runCatching {
        val file = PresetFiles.write(p)
        Toast.makeText(c, "Saved in DirectGames/Presets", Toast.LENGTH_LONG).show()
        Logs.share(c, Logs.lend(c, file), "Share")
    }.isSuccess
    if (!ok) Toast.makeText(c, "The file could not be written", Toast.LENGTH_LONG).show()
}

@Composable
private fun KnobLine(k: Knob, value: String, onAsk: () -> Unit, onSet: (String) -> Unit) = Asked(onAsk) {
    if (k.names.isEmpty()) Line(k.title, onOff(value != "0"), id = k.id, note = k.id) { onSet(if (value != "0") "0" else "1") }
    else Pick(k.title, k.names.map { (v, says) -> Option(says, v, v.takeIf { it != says }) }, value, note = k.id, onPick = onSet)
}

/** What a setting does, in plain words. */
@Composable
private fun KnobSheet(k: Knob, onClose: () -> Unit) = Sheet(k.title, onClose) {
    Text(k.what, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), color = Color.White)
    Name(k.id, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), color = Color.White.copy(alpha = 0.4f), style = MaterialTheme.typography.bodySmall)
}
