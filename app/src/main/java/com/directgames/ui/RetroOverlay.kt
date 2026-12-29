package com.directgames.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.core.Handling
import com.directgames.core.Look
import com.directgames.core.Words
import com.directgames.retro.*
import org.json.JSONObject

/** What lies over a game of an old console: its start and end, what it says, and our menu. */
@Composable
fun RetroOverlay(a: RetroScreen) = AppTheme {
    Box(Modifier.fillMaxSize()) {
        val game = a.game
        val problem = a.problem
        if (a.loading || a.leaving || problem != null) {
            DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
            Backdrop(game.cover.takeIf { it.isFile })
            Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(game.name, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, color = Color.White)
                val first = remember { FocusRequester() }
                FocusFirst(first, a.lost to problem)
                if (problem != null) {
                    Text(problem, textAlign = TextAlign.Center, color = Color.White)
                    Row(Modifier.onFocusChanged { a.selected = it.hasFocus }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PillButton("Back", main = true, focus = first) { a.end() }
                        if (a.logged) PillButton("Share log") { a.shareLogs() }
                    }
                } else {
                    if (!a.leaving && a.progress > 0) LinearProgressIndicator({ a.progress }, Modifier.width(240.dp)) else LinearProgressIndicator(Modifier.width(240.dp))
                    if (a.leaving) Text("Closing the game", color = Color.White)
                    else {
                        if (a.step.isNotEmpty()) Text(a.step, color = Color.White)
                        PillButton("Cancel", Modifier.onFocusChanged { a.selected = it.hasFocus }, focus = first) { a.quit() }
                    }
                }
            }
        }
        a.editor?.let { e -> DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }; EditorPanel(e) }
        a.note?.let { if (!a.loading) Name(it, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = 24.dp).background(Color(0xE6121828), RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 10.dp), color = Color.White, maxLines = 3, textAlign = TextAlign.Center) }
        if (a.menu && problem == null) Menu(a)
    }
}

@Composable
private fun BoxScope.Menu(a: RetroScreen) {
    val game = a.game
    val entry = a.entry ?: return
    Box(Modifier.fillMaxSize().background(Color(0x88000000)))
    DisposableEffect(Unit) { a.menuInFront(true); onDispose { a.menuInFront(false) } }
    val names = listOf("Game", "Console", "Controls", "Frames", "Picture", "HUD")
    val tab = a.tab.coerceIn(names.indices)
    fun go(to: Int) { a.tab = to; a.picks.open = null }
    // As in GameOverlay.
    var version by remember { mutableIntStateOf(0) }
    val list = remember { FocusRequester() }
    var picking by remember { mutableStateOf(false) }
    var cheats by remember { mutableStateOf(false) }
    var keys by remember { mutableStateOf(false) }
    if (picking) LosslessPicker({ picking = false }) { f -> picking = false; a.lossless(f) { it?.let { w -> Toast.makeText(a, w, Toast.LENGTH_LONG).show() } } }
    if (cheats) TextSheet("Cheats", a.cheatsNow, { cheats = false }, lines = 6) { a.cheats(it); cheats = false }
    if (keys) KeysSheet(game.system, a.about, { keys = false }) { ours, theirs -> a.keys(ours, theirs) }
    FocusFirst(list, tab to a.lost, a.lines[tab].focus)
    Column(
        // Upright it lies over the buttons, and the picture stays in view.
        (if (a.upright) Modifier.align(Alignment.BottomCenter).fillMaxHeight(0.62f).wrapContentHeight(Alignment.Bottom) else Modifier.align(Alignment.TopEnd)).safeDrawingPadding().padding(12.dp).widthIn(max = 470.dp).fillMaxWidth()
            .onPreviewKeyEvent { e -> val step = shoulder(e); if (step != 0 && e.type == KeyEventType.KeyDown && e.nativeKeyEvent.repeatCount == 0) go((tab + step + names.size) % names.size); step != 0 }
            .onFocusChanged { a.selected = it.hasFocus }
            .background(Color(0xF2121828), RoundedCornerShape(24.dp)).glass(RoundedCornerShape(24.dp), 0.6f).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Name(game.name, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(game.system.short, color = Cyan, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
            Box(Modifier.size(48.dp).choice(RoundedCornerShape(50)) { a.close() }, contentAlignment = Alignment.Center) { Text("✕", color = Color.White) }
        }
        TabRow(names, tab, keys = 1, side = 12.dp) { go(it) }
        key(tab) {
            CompositionLocalProvider(LocalPicks provides a.picks, LocalLines provides a.lines[tab]) {
                Lines(a.places[tab], Modifier.weight(1f, fill = false).focusRequester(list).focusRestorer().focusGroup()) {
                    (version + a.saved).let {
                        when (tab) {
                            0 -> {
                                Line("Resume") { a.close() }
                                if (a.saves) {
                                    Slots(a)
                                    Line("Save state") { a.save(a.slot) }
                                    if (a.state("${a.slot}").isFile) Line("Load state") { a.load("${a.slot}") }
                                    if (a.state(AUTO).isFile) Line("Load where you stopped", id = "auto") { a.load(AUTO) }
                                }
                                Pick("Speed", RetroScreen.SPEEDS.map { Option(if (it == 1f) "Normal" else "${if (it % 1 == 0f) "${it.toInt()}" else "$it"}x", it) }, a.speed) { a.speed(it); if (it != 1f) a.quick(it) }
                                val discs = a.about?.optInt("discs") ?: 0
                                if (discs > 1) Pick("Disc", (0 until discs).map { Option("Disc ${it + 1}", it) }, a.about?.optInt("disc") ?: 0) { a.disc(it) }
                                Line("Cheats", if (a.cheatsNow.isEmpty()) "Off" else "On") { cheats = true }
                                Pick("Volume", percents(0, 25, 50, 75, 100, off = true), a.volumeNow) { a.volume(it); version++ }
                                Line("Restart the console") { a.reset() }
                                if (a.logged) Line("Share log") { a.shareLogs() }
                                Line("Quit game", warn = true) { a.quit() }
                            }
                            1 -> {
                                ForPick(a)
                                EngineLines(a.core, a.about, { a.now(it.key, it.standard) }) { s, v -> a.set(s, v); version++; if (a.later(s)) a.tell(Words.of("Counts from the next start of the game")) }
                                Pick("Sound delay", listOf(32, 48, 64, 96, 128, 192).map { Option("$it ms", it) }, a.latencyNow) { a.latency(it); version++ }
                            }
                            2 -> {
                                RetroPadLines(game.system, a.about, { a.device(it) }, { keys = true }, { n, v -> a.value(n, v); version++ }) { port, id -> a.device(port, id); version++ }
                                ControlLines(Handling.now, a.layout, true, version, { version++ }, { a.redrawButtons() }, { a.editLayout() }, keys = false) { a.layout(it) }
                            }
                            3 -> {
                                ForPick(a)
                                MadeLines(entry.look, a.adding, { picking = true }) { a.look(it) }
                                RefreshPick(entry.hz, a.rates) { a.hz(it) }
                            }
                            4 -> {
                                ForPick(a)
                                TurnPick(a.turnNow) { a.turn(it); version++ }
                                Pick("Shape", named(RetroScreen.SHAPES), a.shapeNow) { a.shape(it); version++ }
                                Pick("Screen", named(RetroScreen.LOOKS), a.lookNow) { a.surfaceLook(it); version++ }
                                PictureLines(null, entry.look, {}) { a.look(it) }
                            }
                            else -> HudLines(a.hudSize, { a.chooseHud(it) }) { a.redrawHud(); version++ }
                        }
                    }
                }
            }
        }
    }
}

/** How the display is held; across unless the user says otherwise. */
@Composable
internal fun TurnPick(now: String?, set: (String?) -> Unit) = Pick("Orientation", RetroScreen.TURNS.map { (n, v) -> Option<String?>(n, v) }, now.takeIf { it != "across" }) { set(it) }

/** For whom a change counts. */
@Composable
private fun ForPick(a: RetroScreen) = Pick("Changes are for", listOf(Option("This game", false), Option("All {} games".let { Words.of(it, a.game.system.short) }, true)), a.whole) { a.whole = it }

/** The places for saved states, each with its picture. */
@Composable
private fun Slots(a: RetroScreen) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val lines = LocalLines.current
    for (n in 1..RetroScreen.SLOTS) {
        val there = a.saved.let { a.state("$n").isFile }
        val picture = rememberPicture(a.picture("$n").takeIf { there && it.isFile }, 160, a.saved)
        Box(Modifier.weight(1f).aspectRatio(1.33f).choice(RoundedCornerShape(10.dp), 1.03f, onFocus = { lines?.used("slot$n") }) { a.slot = n }.clip(RoundedCornerShape(10.dp)).background(if (a.slot == n) Cyan.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.06f)).padding(2.dp), contentAlignment = Alignment.Center) {
            if (picture != null) Image(picture, null, Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
            Name("$n", Modifier.align(Alignment.BottomEnd).padding(3.dp).background(Color(0xB00B0F1A), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp), color = if (a.slot == n) Cyan else Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** An engine's settings: what most want first, the others in their groups. */
@Composable
internal fun EngineLines(core: Core, about: JSONObject?, now: (Setting) -> String, set: (Setting, String?) -> Unit) {
    val (all, groups) = remember(about) { about?.let { Setting.all(it) } ?: (emptyList<Setting>() to emptyMap()) }
    @Composable fun line(s: Setting) { val v = now(s); Pick(s.name, s.values.map { (value, _) -> Option(s.label(value), value, if (value == s.standard) "Standard".let { Words.of(it) } else null) }, v, s.label(v)) { set(s, it) } }
    val first = core.main.mapNotNull { k -> all.firstOrNull { it.key == k && it.visible } }
    for (s in first) line(s)
    val rest = all.filter { it.visible && it !in first }
    if (rest.isEmpty()) return
    val picks = LocalPicks.current
    val open = picks.unfolded["All settings"] == true
    Line("All settings", "${rest.size}", open = open) { picks.unfolded["All settings"] = !open; picks.open = null }
    if (!open) return
    CompositionLocalProvider(LocalInset provides 10.dp) {
        val by = rest.groupBy { it.group }
        if (by.size == 1) for (s in rest) line(s)
        else for ((g, list) in by) if (g.isEmpty()) for (s in list) line(s) else {
            val title = groups[g] ?: g
            val wide = picks.unfolded["group $g"] == true
            Line(title, "${list.size}", open = wide, id = "group $g") { picks.unfolded["group $g"] = !wide; picks.open = null }
            if (wide) CompositionLocalProvider(LocalInset provides 20.dp) { for (s in list) line(s) }
        }
        if (all.any { now(it) != (core.start[it.key] ?: it.standard) }) Line("Standard settings", warn = true) { for (s in all) if (now(s) != (core.start[s.key] ?: s.standard)) set(s, null) }
    }
}

/** What is special about a console's controllers. */
@Composable
internal fun RetroPadLines(c: Console, about: JSONObject?, plugged: (Int) -> Int, onKeys: () -> Unit, value: (String, String?) -> Unit, device: (Int, Int) -> Unit) {
    Line("Buttons", if (RetroGames.keys(c.id).isEmpty()) "Standard" else "Changed") { onKeys() }
    Line("Left stick as D-pad", onOff(RetroPad(RetroGame("", c.id, "", "")).cross)) { value("cross", if (RetroPad(RetroGame("", c.id, "", "")).cross) "off" else "on") }
    val ports = about?.optJSONArray("controllers")
    for (p in 0 until minOf(2, ports?.length() ?: 0)) {
        val list = ports!!.optJSONArray(p) ?: continue
        val all = (0 until list.length()).map { list.getJSONArray(it) }.map { it.getInt(0) to it.optString(1) }.distinctBy { it.first }
        if (all.size > 1) Pick("Controller {}".let { Words.of(it, "${p + 1}") }, all.map { (id, n) -> Option(n, id) }, plugged(p), all.firstOrNull { it.first == plugged(p) }?.second ?: "Standard") { device(p, it) }
    }
}

/** Which button of the console sits on which of the controller. */
@Composable
internal fun KeysSheet(c: Console, about: JSONObject?, onClose: () -> Unit, set: (Int, Int?) -> Unit) {
    var version by remember { mutableIntStateOf(0) }
    val said = about?.optJSONObject("buttons")
    fun name(t: Int): String { val n = c.names[t] ?: said?.optString("$t")?.removeSuffix(" / ---")?.takeIf { it.isNotEmpty() && it.length < 26 }; return n ?: RetroPad.THEIRS[t] }
    Sheet("Buttons", onClose, bottom = { PillButton("Standard") { for (i in RetroPad.OURS.indices) set(i, null); version++ }; PillButton("Done", main = true) { onClose() } }) {
        version.let {
            val own = RetroGames.keys(c.id)
            for ((i, ours) in RetroPad.OURS.withIndex()) {
                val now = own[i] ?: RetroPad.usual(c.id, i)
                Pick(ours, listOf(Option("Nothing", RetroPad.NONE)) + RetroPad.THEIRS.indices.map { Option(name(it), it) }, now, if (now < 0) "Nothing" else name(now)) { set(i, if (it == RetroPad.usual(c.id, i)) null else it); version++ }
            }
        }
    }
}
