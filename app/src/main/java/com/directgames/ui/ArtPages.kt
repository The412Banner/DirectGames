package com.directgames.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.directgames.R
import com.directgames.core.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable private fun Wait() = LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
@Composable private fun Note(text: String) = Text(text, Modifier.padding(12.dp), color = Color.White)

/** All pictures there are for one place, the user's own, or none. */
@Composable
fun ArtChooser(start: GameEntry, slot: Slot, onClose: () -> Unit, onChange: (GameEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var local by remember { mutableStateOf(false) }
    val list by produceState<Result<List<Artwork.Picture>>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { if (start.steam == null && start.grid == null) emptyList() else Artwork.choices(Artwork.Match(start.title ?: start.name, start.steam, start.grid), slot) } }
    }
    fun act(work: suspend () -> GameEntry?) {
        busy = true; problem = null
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { work() } }
            busy = false
            val g = r.getOrNull()
            if (g != null) { onChange(g); onClose() } else problem = "That did not work"
        }
    }
    fun take(from: String) = act {
        if (!Artwork.save(from, Artwork.file(start, slot))) null
        else Library.change(start.id) { it.copy(ownArt = it.ownArt + slot, artDate = System.currentTimeMillis()) }
    }
    if (local) { FilePicker(slot.title, { local = false }, folder = false, accept = { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }) { local = false; take(it.path) }; return }
    Sheet(slot.title, onClose, scroll = false) {
        problem?.let { Note(it) }
        if (busy) { Wait(); return@Sheet }
        val shape = when (slot) { Slot.COVER -> 2f / 3f; Slot.BACKGROUND -> 2.4f; Slot.LOGO -> 1.8f }
        LazyVerticalGrid(GridCells.Adaptive(if (slot == Slot.COVER) 104.dp else 190.dp), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Line("Automatic", chosen = slot !in start.ownArt) {
                        act { Artwork.file(start, slot).delete(); Library.change(start.id) { it.copy(ownArt = it.ownArt - slot, artDate = 0) }?.let { Artwork.find(it) } }
                    }
                    Line("From this phone", icon = { Drawn(R.drawable.folder) }) { local = true }
                    if (slot != Slot.COVER) Line("None", chosen = slot in start.ownArt && !Artwork.file(start, slot).isFile) {
                        act { Artwork.file(start, slot).delete(); Library.change(start.id) { it.copy(ownArt = it.ownArt + slot, artDate = System.currentTimeMillis()) } }
                    }
                    val l = list
                    if (l == null) Wait() else if (l.isFailure) Note("No connection") else if (l.getOrThrow().isEmpty()) Note("Nothing found")
                }
            }
            items(list?.getOrNull().orEmpty(), key = { it.url }) { p ->
                val small by produceState<ImageBitmap?>(null, p.small) { value = withContext(Dispatchers.IO) { runCatching { Artwork.preview(p.small)?.asImageBitmap() }.getOrNull() } }
                Box(Modifier.fillMaxWidth().aspectRatio(shape).choice(RoundedCornerShape(12.dp), 1.04f) { take(p.url) }.background(Color.White.copy(alpha = 0.07f)).border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(12.dp))) {
                    small?.let { Image(it, p.from, Modifier.fillMaxSize().padding(if (slot == Slot.LOGO) 10.dp else 0.dp), contentScale = if (slot == Slot.LOGO) ContentScale.Fit else ContentScale.Crop) }
                }
            }
        }
    }
}

/** "Which game is this?" */
@Composable
fun MatchChooser(start: GameEntry, onClose: () -> Unit, onChange: (GameEntry) -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf(start.title ?: start.name) }
    var asked by remember { mutableStateOf(text) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    val list by produceState<Result<List<Artwork.Match>>?>(null, asked) { value = null; value = withContext(Dispatchers.IO) { runCatching { Artwork.search(asked.trim()) } } }
    Sheet("Game", { if (!busy) onClose() }, scroll = false) {
        if (busy) { Wait(); return@Sheet }
        if (problem) Note("No connection")
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val l = list
            if (l == null) item { Wait() } else if (l.isFailure) item { Note("No connection") } else {
                if (l.getOrThrow().isEmpty()) item { Note("Nothing found") }
                items(l.getOrThrow()) { m ->
                    Line(m.title, m.year, chosen = m.grid != null && m.grid == start.grid || m.steam != null && m.steam == start.steam) {
                        busy = true; problem = false
                        scope.launch {
                            val r = runCatching { Artwork.find(start, m) }
                            busy = false
                            r.onSuccess { onChange(it); onClose() }.onFailure { problem = true }
                        }
                    }
                }
            }
            item { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(vertical = 6.dp), singleLine = true, label = { Text("Search") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { asked = text })) }
        }
    }
}

/** The clip that plays behind the game: found, none, one of Steam's, or a video of the user's. */
@Composable
fun ClipChooser(game: GameEntry, onClose: () -> Unit, onChoose: (String?) -> Unit) {
    var local by remember { mutableStateOf(false) }
    if (local) { FilePicker("Preview", { local = false }, folder = false, accept = { it.extension.lowercase() in setOf("mp4", "webm", "mkv", "m4v") }) { onChoose(it.path) }; return }
    val list by produceState<List<Artwork.Clip>?>(null) { value = withContext(Dispatchers.IO) { runCatching { game.steam?.let(Artwork::clips) }.getOrNull() ?: emptyList() } }
    Sheet("Preview", onClose) {
        Line("Automatic", chosen = game.clip == null) { onChoose(null) }
        Line("None", chosen = game.clip == "") { onChoose("") }
        Line("From this phone", icon = { Drawn(R.drawable.folder) }) { local = true }
        val l = list
        if (l == null) Wait() else for (c in l) Line(c.title, chosen = c.url == game.clip) { onChoose(c.url) }
    }
}
