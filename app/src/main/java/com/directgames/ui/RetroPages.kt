package com.directgames.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.testTag
import com.directgames.core.PartType
import com.directgames.core.Slot
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.Words
import com.directgames.retro.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.concurrent.thread

/** What stays as it is while other pages are looked at. */
internal class RetroView {
    var console by mutableStateOf<String?>(null)
    var maker by mutableStateOf<Maker?>(null)
    var recent by mutableStateOf(false)
    val consoles = LazyGridState()
    /** The shelf, and the console that stands before the others. */
    var shelf by mutableStateOf(com.directgames.core.Settings.retroShelf)
    val row = LazyListState()
    var front by mutableStateOf<String?>(null)
    val grids = HashMap<String, LazyGridState>()
}

/** The drawing of a console, from libretro's RetroArch pictures (CC BY 4.0). */
@Composable
private fun consolePicture(id: String): ImageBitmap? {
    val context = LocalContext.current
    return remember(id) { runCatching { context.assets.open("consoles/$id.webp").use { android.graphics.BitmapFactory.decodeStream(it) }.asImageBitmap() }.getOrNull() }
}

private val AMBER = Color(0xFFF7B955)

/** All consoles there are games for, and behind each its games. */
@Composable
internal fun RetroPage(activity: MainActivity, view: RetroView, search: String, onClear: () -> Unit, onSearch: () -> Unit, files: (() -> Unit) -> Unit) {
    val scope = rememberCoroutineScope()
    val visits by activity.visits
    fun look() { scope.launch(Dispatchers.IO) { RetroGames.look(); RetroArt.all(view.console) } }
    LaunchedEffect(visits) {
        withContext(Dispatchers.IO) { RetroGames.open(activity); RetroGames.look() }
        thread(name = "retro-art") { RetroArt.all(view.console) }
        // Left over: the last game did not come to its end.
        if (RetroScreen.running.isFile && !activity.runs(":retro")) { val n = RetroScreen.running.readText(); RetroScreen.running.delete(); if (activity.crashed(":retro")) Toast.makeText(activity, Words.of("{} has crashed", n), Toast.LENGTH_LONG).show() }
    }
    var adding by remember { mutableStateOf(false) }
    var settings by remember { mutableStateOf<Console?>(null) }
    var options by remember { mutableStateOf<RetroGame?>(null) }
    /** Its console's own files first, where one is missing. */
    var lacks by remember { mutableStateOf<Console?>(null) }
    fun play(g: RetroGame) { if (RetroGames.missing(g.system).isEmpty()) RetroScreen.open(activity, g) else lacks = g.system }
    val games = RetroGames.games
    val console = Consoles.of(view.console)
    if (console != null && games.none { it.console == console.id }) SideEffect { view.console = null }
    BackHandler(console != null) { view.console = null; onClear() }
    val first = remember { FocusRequester() }
    Column(Modifier.fillMaxSize()) {
        if (console == null && search.isEmpty()) {
            val here = remember(games) { Consoles.all.map { c -> c to games.count { it.console == c.id } }.filter { it.second > 0 } }
            val shown = here.filter { view.maker == null || it.first.maker == view.maker }
            Chips {
                chip("All", "${here.size}".takeIf { view.maker == null }, view.maker == null) { view.maker = null }
                for (m in Maker.entries) if (here.any { it.first.maker == m }) chip(m.title, "${shown.size}".takeIf { view.maker == m }, view.maker == m) { view.maker = m }
                if (games.isNotEmpty()) sign(R.drawable.search, "Search") { onSearch() }
                sign(R.drawable.folder, "Folders") { adding = true }
                if (here.isNotEmpty()) sign(R.drawable.view, "Layout") { view.shelf = !view.shelf; com.directgames.core.Settings.retroShelf = view.shelf }
            }
            if (shown.isEmpty()) Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                if (RetroGames.looking != null) LinearProgressIndicator(Modifier.width(240.dp))
                else {
                    Text(if (RetroGames.folders.isEmpty()) "Games for old consoles, from your own files" else "No games found", color = Color.White, textAlign = TextAlign.Center)
                    FocusFirst(first, Unit)
                    PillButton("Add a folder", main = true, focus = first) { files { adding = true } }
                }
            } else if (view.shelf) {
                FocusFirst(first, view.maker to true)
                ConsoleShelf(view, shown, first, { settings = it }) { view.console = it.id; view.recent = false }
            } else {
                FocusFirst(first, view.maker to false)
                val rows = rememberGridKeys(view.consoles)
                LazyVerticalGrid(GridCells.Adaptive(118.dp), rows.keys.fillMaxSize(), view.consoles, PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(shown, key = { _, c -> c.first.id }) { i, (c, n) -> ConsoleTile(c, n, rows.tile(i).fillMaxWidth(), if (i == 0) first else null, { settings = c }) { view.console = c.id; view.recent = false } }
                }
            }
        } else {
            val mine = remember(games, console, search, view.recent) {
                games.filter { (console == null || it.console == console.id) && (search.isBlank() || it.name.contains(search.trim(), true)) }.let { l -> if (view.recent) l.filter { it.played > 0 }.sortedByDescending { it.played } else l }
            }
            val played = remember(games, console) { games.count { (console == null || it.console == console.id) && it.played > 0 } }
            Chips {
                if (console != null) chip("‹  ${console.title}", null, false) { view.console = null; onClear() }
                chip("All", "${mine.size}".takeIf { !view.recent }, !view.recent) { view.recent = false }
                if (played > 0) chip("Played", "${mine.size}".takeIf { view.recent }, view.recent) { view.recent = true }
                if (console != null) chip("Settings", null, false) { settings = console }
                if (search.isEmpty()) sign(R.drawable.search, "Search") { onSearch() } else chip("$search  ✕", null, true) { onClear() }
            }
            if (mine.isEmpty()) Text("No games found", Modifier.fillMaxWidth().padding(24.dp), color = Color.White, textAlign = TextAlign.Center)
            else {
                FocusFirst(first, view.console to view.recent)
                val grid = view.grids.getOrPut(console?.id ?: "") { LazyGridState() }
                val rows = rememberGridKeys(grid)
                LazyVerticalGrid(GridCells.Adaptive(118.dp), rows.keys.fillMaxSize(), grid, PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(mine, key = { _, g -> g.id }) { i, g -> RetroTile(g, console == null, rows.tile(i), if (i == 0) first else null, { options = g }) { files { play(g) } } }
                }
            }
        }
    }
    if (adding) FoldersSheet({ adding = false }) { look() }
    RetroGames.unknown.firstOrNull()?.let { d ->
        Sheet(Words.of("Which console is \"{}\"?", d.name), { RetroGames.unknown = RetroGames.unknown.drop(1) }) { for (c in Consoles.all) Line(c.title) { RetroGames.add(d, c); RetroGames.unknown = RetroGames.unknown.drop(1); look() } }
    }
    settings?.let { c -> ConsoleSheet(c, { settings = null }) { look() } }
    lacks?.let { c -> ConsoleSheet(c, { lacks = null }, 3) { look() } }
    options?.let { g -> RetroOptions(g, { options = null }, { play(g) }) { settings = g.system } }
}

private class ChipScope(private val add: (@Composable () -> Unit) -> Unit) {
    fun chip(name: String, more: String?, on: Boolean, onClick: () -> Unit) = add { PortChip(name, null, on, more, onClick = onClick) }
    fun sign(picture: Int, said: String, onClick: () -> Unit) = add { PortChip(null, picture, false, said = said, onClick = onClick) }
}

@Composable
private fun Chips(content: ChipScope.() -> Unit) {
    val all = ArrayList<@Composable () -> Unit>()
    ChipScope { all += it }.content()
    LazyRow(Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) { items(all) { it() } }
}

/** The consoles side by side, and above them what the one in front is. */
@Composable
private fun ConsoleShelf(view: RetroView, all: List<Pair<Console, Int>>, first: FocusRequester, onSettings: (Console) -> Unit, onOpen: (Console) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val at = all.indexOfFirst { it.first.id == view.front }.coerceAtLeast(0)
    val (c, n) = all[at]
    val wide = maxWidth > maxHeight
    // On very low screens the shelf has the page to itself.
    val title = maxHeight > 230.dp
    val card = (if (wide) maxHeight * 0.36f else maxHeight * 0.26f).coerceIn(92.dp, 190.dp)
    LaunchedEffect(all.map { it.first.id }) { if (view.row.firstVisibleItemIndex > at || view.row.layoutInfo.visibleItemsInfo.none { it.index == at }) view.row.scrollToItem(at) }
    Column(Modifier.fillMaxSize().onPreviewKeyEvent { e -> if (e.key == Key.ButtonX) { if (e.type == KeyEventType.KeyUp) onSettings(c); true } else false }, Arrangement.Bottom) {
        if (title) Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), Arrangement.spacedBy(10.dp), if (wide) Alignment.Start else Alignment.CenterHorizontally) {
            Name(c.title, color = Color.White, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis, style = if (wide) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium)
            Name(listOfNotNull(c.maker.title.takeIf { c.maker != Maker.OTHER }, Consoles.years[c.id]?.toString(), if (n == 1) Words.of("1 game") else Words.of("$n games")).joinToString("  ·  "), color = Color.White.copy(alpha = 0.8f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PillButton("Open", main = true) { onOpen(c) }
                PillButton("Settings", Modifier.background(Night.copy(alpha = 0.42f), RoundedCornerShape(50)), sign = "X") { onSettings(c) }
            }
        }
        LazyRow(Modifier.testTag("consoles"), view.row, PaddingValues(start = 24.dp, end = 24.dp, top = 12.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(all, key = { _, x -> x.first.id }) { i, (x, k) ->
                // A touch brings a console to the front, the next one opens it.
                ConsoleTile(x, k, Modifier.width(card), if (i == at) first else null, { view.front = x.id; onSettings(x) }, { view.front = x.id }, onShelf = true, chosen = i == at) { if (i == at) onOpen(x) else view.front = x.id }
            }
        }
    }
}

/** Behind the shelf: the chosen console, large; the user's own picture where there is one. */
@Composable
internal fun RetroScene(view: RetroView, search: String, wide: Boolean) {
    val inside = Consoles.of(view.console)
    val games = RetroGames.games
    val here = remember(games, view.maker) { Consoles.all.filter { c -> (view.maker == null || c.maker == view.maker) && games.any { it.console == c.id } } }
    val c = inside ?: here.firstOrNull { it.id == view.front } ?: here.firstOrNull()
    val own = c?.let { RetroArt.own(it.id, Slot.BACKGROUND) }?.takeIf { it.isFile }
    if (c == null || inside != null || search.isNotEmpty() || !view.shelf) { Backdrop(own.takeIf { search.isEmpty() && inside != null }); return }
    val deep = com.directgames.core.Settings.art == "3d" && moving()
    Sway.Run(deep)
    Crossfade(c.id to RetroGames.art, Modifier.fillMaxSize().background(Night).clipToBounds(), if (moving()) tween(320) else snap(), label = "console") { (id, art) ->
        val x = Consoles.of(id) ?: return@Crossfade
        val picture = rememberPicture(RetroArt.own(id, Slot.BACKGROUND), 1920, art)
        Box(Modifier.fillMaxSize()) {
            val part = Modifier.fillMaxWidth().fillMaxHeight(if (wide) 1f else 0.62f)
            if (picture != null) Image(picture, null, part.floating(deep, -16f, 1.6f, 1.12f), contentScale = ContentScale.Crop)
            else {
                val colour = Color(x.colour)
                Box(part.drawBehind { drawRect(Brush.radialGradient(listOf(colour.copy(alpha = 0.95f), colour.copy(alpha = 0.55f), Color.Transparent), Offset(size.width * if (wide) 0.75f else 0.5f, size.height * 0.36f), size.maxDimension * if (wide) 0.72f else 0.8f)) })
                consolePicture(id)?.let { Image(it, null, part.wrapContentSize(BiasAlignment(if (wide) 0.86f else 0f, if (wide) -0.72f else 0f)).fillMaxWidth(if (wide) 0.42f else 0.7f).fillMaxHeight(if (wide) 0.66f else 0.62f).floating(deep, 9f, 5f), contentScale = ContentScale.Fit) }
            }
        }
    }
    if (wide) Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Night.copy(alpha = 0.7f), 0.5f to Night.copy(alpha = 0.1f), 1f to Color.Transparent)))
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Night.copy(alpha = 0.35f), 0.2f to Color.Transparent, 0.4f to Night.copy(alpha = 0.08f), (if (wide) 0.72f else 0.55f) to Night.copy(alpha = 0.86f), (if (wide) 1f else 0.62f) to Night, 1f to Night)))
}

@Composable
internal fun ConsoleTile(c: Console, games: Int, modifier: Modifier, focus: FocusRequester?, onLong: () -> Unit, onFocus: () -> Unit = {}, onShelf: Boolean = false, chosen: Boolean = false, onClick: () -> Unit) {
    val colour = Color(c.colour)
    val lacks = RetroGames.missing(c).isNotEmpty()
    val own = rememberPicture(RetroArt.own(c.id, Slot.COVER), 400, RetroGames.art)
    Column(modifier.choice(RoundedCornerShape(14.dp), 1.04f, focus, onFocus, onLong, onClick = onClick).background(if (onShelf) Color(0xFF151C2E) else Color.White.copy(alpha = 0.05f)).then(if (chosen) Modifier.border(2.5.dp, Brush.linearGradient(listOf(Cyan, Indigo)), RoundedCornerShape(14.dp)) else Modifier)) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.92f).background(Brush.radialGradient(listOf(colour, colour.copy(alpha = 0.35f)))), contentAlignment = Alignment.Center) {
            if (own != null) Image(own, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else consolePicture(c.id)?.let { Image(it, null, Modifier.fillMaxSize(0.74f), contentScale = ContentScale.Fit) } ?: Text(c.short, color = Color.White, fontWeight = FontWeight.Black)
            if (lacks) Text("BIOS missing", Modifier.align(Alignment.TopStart).padding(6.dp).background(Color(0xD90B0F1A), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp), color = AMBER, fontWeight = FontWeight.Bold, maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
        Row(Modifier.padding(horizontal = 9.dp, vertical = 7.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Name(c.title, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            Name("$games", color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun RetroTile(g: RetroGame, says: Boolean, modifier: Modifier, focus: FocusRequester?, onLong: () -> Unit, onClick: () -> Unit) {
    val colour = Color(g.system.colour)
    Column(modifier.fillMaxWidth().choice(RoundedCornerShape(14.dp), 1.04f, focus, onLong = onLong, onClick = onClick).background(Color.White.copy(alpha = 0.05f))) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.74f).background(Brush.verticalGradient(listOf(colour.copy(alpha = 0.75f), colour.copy(alpha = 0.25f)))), contentAlignment = Alignment.Center) {
            val picture = rememberPicture(g.cover.takeIf { it.isFile }, 400, RetroGames.art)
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = if (picture.width > picture.height * 0.9f) ContentScale.Fit else ContentScale.Crop)
            else Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                consolePicture(g.console)?.let { Image(it, null, Modifier.size(44.dp), alpha = 0.6f) }
                Name(g.name, Modifier.padding(horizontal = 8.dp), color = Color.White.copy(alpha = 0.85f), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            }
            if (says) Text(g.system.short, Modifier.align(Alignment.TopStart).padding(6.dp).background(Color(0xD90B0F1A), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp), color = Color.White, fontWeight = FontWeight.Bold, maxLines = 1, style = MaterialTheme.typography.labelSmall)
        }
        Name(g.name, Modifier.padding(horizontal = 9.dp, vertical = 7.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The user's folders: one for all consoles, or one console's. */
@Composable
private fun FoldersSheet(onClose: () -> Unit, look: () -> Unit) {
    var picking by remember { mutableStateOf(false) }
    var one by remember { mutableStateOf<File?>(null) }
    if (picking) {
        FilePicker("Folder with games", { picking = false }, folder = true, accept = { false }) { d ->
            picking = false
            // A folder that is itself a console's, or one with a folder for each.
            val inside = d.listFiles().orEmpty().filter { it.isDirectory }
            if (Consoles.named(d.name) != null || inside.any { Consoles.named(it.name) != null }) { RetroGames.add(d); look() } else one = d
        }
        return
    }
    one?.let { d ->
        Sheet(Words.of("What is in \"{}\"?", d.name), { one = null }) {
            Line("A folder for each console", chosen = false) { RetroGames.add(d); one = null; look() }
            for (c in Consoles.all) Line(c.title) { RetroGames.add(d, c); one = null; look() }
        }
        return
    }
    var gone by remember { mutableStateOf<RetroGames.Folder?>(null) }
    gone?.let { f -> Sheet(f.path, { gone = null }, bottom = { PillButton("Take out", main = true) { thread { RetroGames.remove(f) }; gone = null } }) { Text("Its games are no longer shown. The files stay where they are.", color = Color.White) }; return }
    Sheet("Folders", onClose, bottom = { if (RetroGames.folders.isNotEmpty()) PillButton("Look again") { look(); onClose() }; PillButton("Add a folder", main = true) { picking = true } }) {
        if (RetroGames.folders.isEmpty()) Text("Choose your folder with games, or the folder of one console. BIOS files in it are found, too.", Modifier.padding(horizontal = 8.dp), color = Color.White)
        for (f in RetroGames.folders) Line(File(f.path).name, Consoles.of(f.console)?.short ?: "All consoles", note = f.path, id = f.path, icon = { Drawn(R.drawable.folder) }) { gone = f }
        RetroGames.looking?.let { Text(if (it.isEmpty()) "Looking for games" else Words.of("Looking for games") + ": $it", Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** Everything about one console: its engine's settings, its buttons, its BIOS. */
@Composable
private fun ConsoleSheet(c: Console, onClose: () -> Unit, first: Int = 0, look: () -> Unit) {
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(first) }
    var version by remember { mutableIntStateOf(0) }
    var keys by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf(false) }
    var own by remember { mutableStateOf<Slot?>(null) }
    val scope = rememberCoroutineScope()
    val core = remember(version) { RetroGames.core(c) }
    val about = remember(core) { RetroGames.about(core) }
    if (keys) { KeysSheet(c, about, { keys = false; version++ }) { o, t -> RetroGames.keys(c.id, o, t) }; return }
    if (file) { FilePicker("BIOS file", { file = false }, folder = false, accept = { it.length() in 256..16_777_216L }) { f -> file = false; val b = runCatching { RetroGames.take(f, c.bios) }.getOrNull(); if (b == null) Toast.makeText(context, Words.of("This is no BIOS file {} can use", c.title), Toast.LENGTH_LONG).show(); version++ }; return }
    own?.let { slot -> FilePicker(slot.title, { own = null }, folder = false, accept = { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }) { f -> own = null; scope.launch(Dispatchers.IO) { if (!RetroArt.own(c.id, slot, f)) withContext(Dispatchers.Main) { Toast.makeText(context, "That did not work", Toast.LENGTH_LONG).show() } } }; return }
    // The BIOS stays the fourth: a start that lacks one opens it.
    val names = listOf("Settings", "Controls", "Engine") + (if (c.bios.isNotEmpty()) listOf("BIOS") else emptyList()) + "Art"
    Sheet(c.title, onClose, tabs = names, tab = tab, onTab = { tab = it }, width = 620.dp) {
        version.let {
            when (tab) {
                0 -> {
                    Line("Go on where you stopped", onOff(RetroGames.value(c.id, "resume") == "on")) { RetroGames.value(c.id, "resume", if (RetroGames.value(c.id, "resume") == "on") null else "on"); version++ }
                    TurnPick(RetroGames.value(c.id, "turn")) { RetroGames.value(c.id, "turn", it); version++ }
                    Pick("Shape", named(RetroScreen.SHAPES), RetroGames.value(c.id, "shape")?.toIntOrNull() ?: 0) { RetroGames.value(c.id, "shape", "$it"); version++ }
                    Pick("Screen", named(RetroScreen.LOOKS), RetroGames.value(c.id, "look")?.toIntOrNull() ?: 0) { RetroGames.value(c.id, "look", "$it"); version++ }
                    val now = remember(version, core) { core.start + RetroGames.settings(c.id, core) }
                    EngineLines(core, about, { now[it.key] ?: it.standard }) { s, v -> RetroGames.set(c.id, core, s.key, v); version++ }
                }
                1 -> RetroPadLines(c, about, { RetroGames.device(c, core.id, null, it) }, { keys = true }, { n, v -> RetroGames.value(c.id, n, v); version++ }) { port, id -> RetroGames.value(c.id, "device$port", "$id"); version++ }
                2 -> EngineTab(c, core) { version++ }
                names.lastIndex -> RetroGames.art.let {
                    for (slot in listOf(Slot.COVER, Slot.BACKGROUND)) Pick(slot.title, listOf(Option("Automatic", false), Option("From this phone", true)), RetroArt.own(c.id, slot).isFile) { mine -> if (mine) own = slot else RetroArt.own(c.id, slot, null) }
                }
                else -> {
                    for (b in c.bios) { val there = RetroGames.at(b) != null; Line(b.name.substringAfterLast('/').let { if (it == "*") "PlayStation 2 BIOS" else it }, if (there) "✓" else if (b.needed) "Missing" else "Not needed", tint = if (there) Color(0xFF34D399) else if (b.needed) AMBER else null) { file = true } }
                    Line("Choose a file") { file = true }
                    Text("BIOS files are looked for in your folders, whatever they are called. They come only from your own console.", Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun EngineTab(c: Console, core: Core, changed: () -> Unit) {
    val scope = rememberCoroutineScope()
    var part by remember { mutableStateOf<Float?>(null) }
    var wrong by remember { mutableStateOf<String?>(null) }
    if (c.cores.size > 1) Pick("Engine", c.cores.map { id -> Consoles.cores.getValue(id) }.mapIndexed { i, k -> Option(k.title, k.id, if (i == 0) Words.of("Recommended") else null) }, core.id) { RetroGames.core(c.id, if (it == c.core) null else it); changed() }
    else Line("Engine", core.title) {}
    var adding by remember { mutableStateOf(false) }
    if (core.vulkan) PartPick("Graphics driver", PartType.DRIVER, RetroGames.value(c.id, "driver"), { adding = true }) { RetroGames.value(c.id, "driver", it); changed() }
    if (adding) AddComponent(generateSequence(LocalContext.current) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<MainActivity>().first(), PartType.DRIVER, { adding = false; changed() }) { RetroGames.value(c.id, "driver", it.name); changed() }
    val here = RetroEngines.file(core).isFile
    Line("Licence", core.licence) {}
    if (here) Line("On this device", "${size(RetroEngines.size(core))} · ${day(RetroEngines.date(core))}") {}
    part?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth().padding(8.dp)) }
    wrong?.let { Text(it, Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.error) }
    fun get(again: Boolean) { if (part != null) return; part = 0f; wrong = null; scope.launch { withContext(Dispatchers.IO) { runCatching { RetroEngines.get(core, again) { part = it } } }.onFailure { wrong = it.message ?: "No connection" }; part = null; changed() } }
    Line(if (here) "Get the newest version" else "Download") { get(true) }
    if (here) Line("Delete the engine", warn = true) { RetroEngines.remove(core); changed() }
    Text("The engines are made by others and come from libretro, as in RetroArch.", Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
}

/** One game: its engine, its cover, its file. */
@Composable
private fun RetroOptions(g: RetroGame, onClose: () -> Unit, onPlay: () -> Unit, onConsole: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    var picture by remember { mutableStateOf(false) }
    if (picture) { FilePicker("Cover", { picture = false }, folder = false, accept = { it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }) { f -> picture = false; scope.launch(Dispatchers.IO) { if (runCatching { RetroArt.keep(f.readBytes(), g.cover) }.getOrDefault(false)) RetroGames.art++ } }; return }
    val main = remember { FocusRequester() }
    Sheet(g.name, onClose, bottom = { PillButton("Play", main = true, focus = main) { onClose(); onPlay() } }) {
        version.let {
            val c = g.system
            val core = RetroGames.core(g)
            if (c.cores.size > 1) Pick("Engine", listOf(Option(Words.of("As for {}", c.short) + " (${RetroGames.core(c).title})", "")) + c.cores.map { Option(Consoles.cores.getValue(it).title, it) }, RetroGames.value(g.id, "core").orEmpty(), core.title) { RetroGames.core(g.id, it.ifEmpty { null }); version++ }
            Line("Settings for {}".let { Words.of(it, c.title) }) { onClose(); onConsole() }
            if (RetroGames.settings(g.id, core).isNotEmpty()) Line("Own settings of this game", "Remove", warn = true) { RetroGames.reset(g.id, core); version++ }
            Line("Choose a cover") { picture = true }
            Line("Find the cover again") { g.cover.delete(); RetroGames.art++; scope.launch(Dispatchers.IO) { val ok = runCatching { RetroArt.find(g) }.getOrDefault(false); if (ok) RetroGames.art++; withContext(Dispatchers.Main) { if (!ok) Toast.makeText(context, Words.of("No cover found"), Toast.LENGTH_SHORT).show() } } }
            ShareLog(com.directgames.core.Logs.of(g.name, g.id, g.system.title))
            Line("File", note = g.file) {}
            if (g.discs.size > 1) Line("Discs", "${g.discs.size}") {}
        }
    }
}

/** Whether one of the app's other processes is there. */
/** Whether it ended by a fault of its own, not by the user's or Android's hand. */
private fun MainActivity.crashed(name: String) = getSystemService(android.app.ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 16).firstOrNull { it.processName.endsWith(name) }?.reason in setOf(android.app.ApplicationExitInfo.REASON_CRASH, android.app.ApplicationExitInfo.REASON_CRASH_NATIVE, android.app.ApplicationExitInfo.REASON_ANR, android.app.ApplicationExitInfo.REASON_INITIALIZATION_FAILURE)
internal fun MainActivity.runs(name: String) = getSystemService(android.app.ActivityManager::class.java).runningAppProcesses.orEmpty().any { it.processName.endsWith(name) }
