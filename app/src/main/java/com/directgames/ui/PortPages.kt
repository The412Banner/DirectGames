package com.directgames.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.directgames.MainActivity
import com.directgames.R
import com.directgames.core.Details
import com.directgames.core.Library
import com.directgames.core.Words
import com.directgames.ports.*
import com.directgames.stores.CloudSaves
import com.directgames.stores.Downloads
import com.directgames.stores.Offer
import com.directgames.stores.Owned
import com.directgames.stores.Shelf
import com.directgames.stores.StoreId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.CompletableFuture
import kotlin.concurrent.thread

internal enum class PortFilter(val title: String) { ALL("All"), YOURS("Your games"), INSTALLED("Installed"), UPDATES("Updates") }
internal enum class PortSort(val title: String) { SUGGESTED("Suggested"), POPULAR("Most popular"), UPDATED("Recently updated"), ADDED("Newest"), NAME("By name") }

/** What stays as it is while other pages are looked at. */
internal class PortView {
    var filter by mutableStateOf(PortFilter.ALL)
    var sort by mutableStateOf(PortSort.SUGGESTED)
    /** Only these: the ports of one game. */
    var only by mutableStateOf<Set<String>?>(null)
    val grid = LazyGridState()
}

internal class PortLine(val port: PortCatalog.Port, val found: List<PortMatch.Found>, val installed: PortApk.Installed?) {
    val update get() = Ports.update(port, installed)
    fun fits(f: PortFilter) = when (f) { PortFilter.ALL -> true; PortFilter.YOURS -> found.isNotEmpty() && installed == null; PortFilter.INSTALLED -> installed != null; PortFilter.UPDATES -> update != null }
    fun fits(words: List<String>) = words.all { w -> (port.titles + port.repos).any { it.contains(w, true) } }
    /** Installed ones first, then games whose files are here, then owned ones. */
    val rank get() = when { installed != null -> 0; found.any { it.installed } -> 1; found.isNotEmpty() -> 2; else -> 3 }
}

internal fun portLines(all: List<PortLine>, search: String, only: Set<String>?, filter: PortFilter, sort: PortSort): List<PortLine> {
    val words = if (only != null) emptyList() else search.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val name = compareBy<PortLine> { it.port.name.lowercase() }
    return all.filter { (only == null || it.port.id in only) && it.fits(filter) && it.fits(words) }.sortedWith(when (sort) {
        PortSort.SUGGESTED -> compareBy<PortLine> { it.rank }.thenByDescending { it.port.downloads }.then(name)
        PortSort.POPULAR -> compareByDescending<PortLine> { it.port.downloads }.then(name)
        PortSort.UPDATED -> compareByDescending<PortLine> { it.port.updated }.then(name)
        PortSort.ADDED -> compareByDescending<PortLine> { it.port.added }.then(name)
        PortSort.NAME -> name
    })
}

/** The lists are written in Markdown. */
internal fun plainText(md: String): String = md.replace(Regex("\\*\\*([^*]+)\\*\\*"), "$1").replace(Regex("(?<![\\w*])\\*([^*\\n]+)\\*"), "$1").replace(Regex("`([^`]+)`"), "$1").replace(Regex("\\[([^\\]]+)]\\(([^)]+)\\)"), "$1").trim()

@Composable
private fun netPicture(url: String?): ImageBitmap? = key(url) {
    val file by produceState<File?>(null) { value = url?.let { withContext(Shelf.few) { Details.picture(it) } } }
    rememberPicture(file, 360)
}

private val GREEN = Color(0xFF34D399)
private val AMBER = Color(0xFFF7B955)

/** All ports there are, the user's own first. */
@Composable
internal fun RecompsPage(view: PortView, search: String, onClear: () -> Unit, onSearch: () -> Unit, onOpen: (String) -> Unit) {
    // Asked for by coming here; the lists are looked at again only when they are some hours old.
    LaunchedEffect(Shelf.owned.values.sumOf { it.size }) { Ports.refresh() }
    val all = remember(Ports.list, Ports.found, Ports.installed) { Ports.list.map { PortLine(it, Ports.found[it.id].orEmpty(), Ports.installed[it.id]?.firstOrNull()) } }
    val shown = remember(all, search, view.only, view.filter, view.sort) { portLines(all, search, view.only, view.filter, view.sort) }
    val first = remember { FocusRequester() }
    var sorting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(end = 12.dp), Arrangement.spacedBy(5.dp), Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(start = 14.dp, top = 8.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                items(PortFilter.entries.filter { f -> f != PortFilter.UPDATES || view.filter == f || all.any { it.fits(f) } }, key = { it.name }) { f ->
                    val n = remember(all, search, view.only, f) { portLines(all, search, view.only, f, PortSort.NAME).size }
                    PortChip(f.title, null, f == view.filter, "$n") { view.filter = f }
                }
            }
            if (view.filter == PortFilter.UPDATES && all.any { it.fits(PortFilter.UPDATES) }) PortChip("Update all", null, false) { Ports.updateAll() }
            PortChip(search.takeIf { it.isNotEmpty() }?.let { "$it  ✕" }, R.drawable.search.takeIf { search.isEmpty() }, search.isNotEmpty(), said = "Search") { if (search.isEmpty()) onSearch() else { view.only = null; onClear() } }
            PortChip(null, R.drawable.view, false, said = "Order") { sorting = true }
        }
        when {
            all.isEmpty() && Ports.loading -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(24.dp))
            shown.isEmpty() -> Column(Modifier.fillMaxWidth().padding(24.dp), Arrangement.spacedBy(14.dp), Alignment.CenterHorizontally) {
                Text(if (all.isEmpty()) "No connection" else "No games found", color = Color.White)
                if (all.isEmpty()) PillButton("Again", main = true, focus = first) { Ports.refresh(force = true) }
            }
            else -> {
                FocusFirst(first, view.filter to view.sort)
                val rows = rememberGridKeys(view.grid)
                LazyVerticalGrid(GridCells.Adaptive(112.dp), rows.keys.fillMaxSize(), view.grid, PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(shown, key = { _, l -> l.port.id }) { i, l -> PortTile(l, rows.tile(i), if (i == 0) first else null) { onOpen(l.port.id) } }
                }
            }
        }
    }
    if (sorting) Sheet("Order", { sorting = false }) { for (s in PortSort.entries) Line(s.title, chosen = s == view.sort) { view.sort = s; sorting = false } }
}

@Composable
internal fun PortChip(name: String?, picture: Int?, on: Boolean, more: String? = null, said: String? = null, onClick: () -> Unit) = Row(
    Modifier.choice(RoundedCornerShape(50), onClick = onClick).background(if (on) Cyan else Color(0xA8101A2C)).height(38.dp).widthIn(min = 38.dp).padding(horizontal = if (name == null) 10.dp else 13.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp, Alignment.CenterHorizontally),
) {
    val ink = if (on) Color(0xFF00252C) else Color.White
    if (picture != null) Image(painterResource(picture), said?.let { Words.of(it) }, Modifier.size(17.dp), colorFilter = ColorFilter.tint(ink))
    if (name != null) Text(name, color = ink, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1, style = MaterialTheme.typography.labelLarge)
    if (more != null) Name(more, color = ink.copy(alpha = 0.7f), maxLines = 1, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun PortTile(l: PortLine, modifier: Modifier, focus: FocusRequester?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val working = Ports.Kind.entries.any { Ports.job(l.port, it) != null }
    val (word, colour) = when {
        working -> "Working" to Cyan; l.update != null -> "Update" to AMBER; l.installed != null -> "Installed" to GREEN
        l.found.any { it.installed } -> "Files are here" to Cyan; l.found.isNotEmpty() -> "Owned" to Color(0xFFB6C2D9); else -> null to Color.White
    }
    Column(modifier.fillMaxWidth().choice(shape, 1.04f, focus, onClick = onClick).background(Color.White.copy(alpha = 0.05f))) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.72f).background(Brush.verticalGradient(listOf(Color(0xFF26324F), Color(0xFF151C2E)))), contentAlignment = Alignment.Center) {
            val picture = netPicture(l.port.cover)
            if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Name(l.port.name, Modifier.padding(8.dp), color = Color.White.copy(alpha = 0.6f), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
            if (word != null) Text(word, Modifier.align(Alignment.TopStart).padding(6.dp).background(Color(0xD90B0F1A), RoundedCornerShape(7.dp)).padding(horizontal = 6.dp, vertical = 2.dp), color = colour, fontWeight = FontWeight.Bold, maxLines = 1, style = MaterialTheme.typography.labelSmall)
            l.found.firstOrNull()?.copy?.store?.let { s -> Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).background(Color(0xD90B0F1A), RoundedCornerShape(7.dp)).padding(3.dp)) { Image(painterResource(s.picture), null, Modifier.size(15.dp)) } }
        }
        Name(l.port.name, Modifier.padding(horizontal = 9.dp, vertical = 7.dp), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

/** One port's work among the downloads. */
@Composable
internal fun PortRow(j: Ports.Job, onClick: () -> Unit = {}) = LoadRow({ Drawn(R.drawable.android_game, 18) }, j.title, if (j.total > 0 || j.state == Ports.State.LOADING) j.part else null, portWork(j), false, percent = j.total > 0, onClick = onClick)

private fun portWork(j: Ports.Job): String = j.says ?: if (j.state == Ports.State.WAITING) "Waiting" else listOfNotNull(
    if (j.speed > 0) "${"%.1f".format(j.speed / 1e6)} MB/s" else Words.of("Starting"), if (j.total > 0) Words.of("{} of {}", Words.of(size(j.done)), Words.of(size(j.total))) else null).joinToString(" · ")

/** Where the game's files can come from. */
private sealed class From {
    abstract val name: String
    class Here(val copy: PortMatch.Copy) : From() { override val name get() = copy.title + (copy.store?.let { " (${it.short})" } ?: "") }
    class Shop(val owned: Owned) : From() { override val name get() = Words.of("Download from {}", owned.store.short) }
    class Folder(val dir: File) : From() { override val name get() = dir.path }
}

private enum class To(val title: String) { APP("The app's folder"), NEW("New folder"), ZIP("ZIP file"), OTHER("Another folder") }

/** One port: getting it, giving it the game's files, and what works with it. */
@Composable
internal fun PortSheet(activity: MainActivity, port: PortCatalog.Port, files: (() -> Unit) -> Unit, onClose: () -> Unit) {
    var tab by remember(port.id) { mutableIntStateOf(0) }
    var picked by remember(port.id) { mutableStateOf<PortCatalog.Apk?>(null) }
    val build = picked?.let { b -> port.apks.firstOrNull { it.repo == b.repo && it.pkg == b.pkg } } ?: Ports.build(port)
    val all = Ports.installed[port.id].orEmpty()
    val inst = if (build == null) all.firstOrNull() else all.firstOrNull { (build.pkg ?: it.pkg) == it.pkg && (it.repo == null || it.repo == build.repo) }
    val update = Ports.update(port, inst)
    val visits by activity.visits
    var needAt by remember(port.id) { mutableIntStateOf(0) }
    val needs = remember(port) { port.needs.ifEmpty { listOf(null) } }
    // The instructions name one build's folder; another build has its own.
    val need = needs.getOrNull(needAt)?.let { n ->
        val mine = build?.pkg
        val parts = n.path?.split('/')
        val other = port.packages.firstOrNull { it != mine && parts?.contains(it) == true }
        if (mine != null && other != null) n.withPath(parts!!.joinToString("/") { if (it == other) mine else it }, n.pathSource) else n
    }
    val app = Ports.job(port, Ports.Kind.APP)
    val copying = Ports.job(port, Ports.Kind.FILES)
    val places by produceState<List<String?>?>(null, port.id, needs, Ports.placed, copying == null, visits) { value = withContext(Dispatchers.IO) { needs.map { runCatching { Ports.place(port, it) }.getOrNull() } } }
    val there = places
    val whole = there?.all { it != null } == true
    val fill = remember(port.id, need?.id, need?.path, Ports.found[port.id]) { Fill(port, need) }
    fill.Watch()
    var browse by remember { mutableStateOf<String?>(null) }
    var saves by remember(port.id) { mutableIntStateOf(0) }

    browse?.let { what ->
        val roots = remember { storages(activity).map { it.dir } }
        FilePicker(if (what == "saves") "Where the app keeps its saves" else if (what == "from") "Folder with the game" else "Another folder", { browse = null }, folder = true, accept = { false }) { d ->
            when (what) {
                "from" -> fill.from = From.Folder(d)
                "to" -> { fill.other = d; fill.to = To.OTHER }
                else -> if (PortSaves.fits(d, roots)) { PortSaves.folder(port, d); saves++ } else Toast.makeText(activity, Words.of("Choose a folder that holds only the saves"), Toast.LENGTH_LONG).show()
            }
            browse = null
        }
        return
    }
    fun install(b: PortCatalog.Apk) { if (PortApk.allowed(activity)) Ports.install(port, b) else PortPlay.then({ PortApk.allowed(activity) }, { PortApk.ask(activity) }) { Ports.install(port, b) } }
    val main = remember { FocusRequester() }
    Sheet(port.name, onClose, tabs = listOf("Setup", "What works", "About"), tab = tab, onTab = { tab = it }, width = 620.dp, part = inst != null, bottom = {
        if (app != null) { PillButton("Stop") { Ports.stop(app) }; if (app.says == Ports.ANDROID) PillButton("Go on", main = true) { PortApk.again(activity) } }
        else if (inst != null && update != null) PillButton("Update") { install(update) }
        if (copying != null) PillButton("Stop copying") { Ports.stop(copying) }
        else if (there != null && there.getOrNull(needAt) == null && fill.from != null) PillButton(fill.word, main = inst != null, enabled = fill.ready) { files { fill.go() } }
        if (app == null && inst == null) PillButton(Words.of("Install") + (build?.size?.takeIf { it > 0 }?.let { " · " + Words.of(size(it)) } ?: ""), main = true, enabled = build != null, focus = main) { build?.let(::install) }
        else if (inst != null) PillButton("Play", main = whole, focus = main) { PortPlay.start(port.name, inst.pkg) }
    }) {
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        @Composable fun wrong(kind: Ports.Kind) { Ports.problems["${port.id}:$kind"]?.let { Text(it, Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) } }
        when (tab) {
            0 -> {
                if (port.description.isNotBlank()) Name(plainText(port.description), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = Color.White.copy(alpha = 0.85f), maxLines = 4, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                // ---- the app
                if (port.apks.size > 1) Pick("Made by", port.apks.map { b -> Option(b.label ?: b.repo.substringBefore('/'), b.repo to b.pkg, listOfNotNull(b.tag.ifBlank { null }, Words.of("Test version").takeIf { b.beta }, Words.of("Two screens").takeIf { b.dualScreen }).joinToString(" · ")) }, build?.let { it.repo to it.pkg }) { k -> picked = port.apks.firstOrNull { it.repo to it.pkg == k } }
                if (app != null) PortRow(app)
                else if (inst != null) State("App", listOfNotNull(inst.tag ?: inst.version, update?.let { "→ ${it.tag}" }).joinToString(" "), true)
                else State("App", "Not installed", false)
                when (inst?.trust) {
                    PortApk.Trust.OLD_KEY -> Hint("Its maker signs with a new key. Uninstall it, then install it again")
                    PortApk.Trust.UNKNOWN_SIGNER -> Hint("This copy is by somebody else. It is not updated from here")
                    PortApk.Trust.UNVERIFIED -> Hint("Not installed from here, so it is not updated")
                    else -> {}
                }
                wrong(Ports.Kind.APP)
                // ---- the files
                if (needs.size > 1) Pick("Game files", needs.mapIndexed { i, n -> Option(n?.label.orEmpty(), i, if (there?.getOrNull(i) != null) "✓" else null) }, needAt) { needAt = it }
                val at = there?.getOrNull(needAt)
                if (copying != null) PortRow(copying)
                else State("Game files", at ?: "Missing", at != null)
                need?.instructions?.takeIf { it.isNotBlank() }?.let { Name(plainText(it), Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = soft, style = MaterialTheme.typography.bodySmall) }
                need?.os?.let { os -> Hint(Words.of("It needs the {} version of the game", if (os == "macos") "Mac" else "Linux")) }
                if (at != null && inst != null) { if (fill.asks(at)) Hint("Choose this folder in the app when it asks for the game", calm = true) else if (PortApk.wantsFiles(activity, inst.pkg)) Line("Let the app read the files") { PortApk.openFileAccess(activity, inst.pkg) } }
                wrong(Ports.Kind.FILES)
                if (copying == null) {
                    @Composable fun lines() = FillLines(fill, { browse = "from" }, { browse = "to" }, at != null, files)
                    // With the files in place this is seldom needed again.
                    if (at != null) Fold("Get the files again", "") { lines() } else lines()
                }
            }
            1 -> Works(port, build, inst, needs, saves, { browse = "saves" }, files) { saves++ }
            else -> {
                fun web(url: String) { runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
                Line("Game", port.game.ifBlank { port.name }) { }
                build?.let { b -> Line("Made by", b.repo) { web("https://github.com/${b.repo}") } }
                if (port.downloads > 0) Line("Downloads", "%,d".format(Words.locale, port.downloads)) { }
                build?.takeIf { it.rating > 0 }?.let { Line("Rating", "%.1f / 5".format(Words.locale, it.rating)) { } }
                build?.published?.take(10)?.takeIf { it.isNotEmpty() }?.let { Line("Released", it) { } }
                for (f in PortCatalog.FEEDS) if (f.id in port.sources) Line("Listed by", f.name) { web(f.site) }
                if (inst != null) {
                    val mine = remember(saves, visits) { Library.load().any { it.app == inst.pkg } }
                    Line("Among your games", if (mine) "On" else "Off") {
                        if (mine) Library.load().firstOrNull { it.app == inst.pkg }?.let { g -> thread { runCatching { Library.remove(g, deleteSaves = true) } } } else com.directgames.core.AndroidGames.all(activity).firstOrNull { it.id == inst.pkg }?.let { com.directgames.core.AndroidGames.add(activity, it) }
                        saves++
                    }
                    Line("Uninstall", warn = true) { PortApk.uninstall(activity, inst.pkg) }
                }
                Hint("The apps are made by others. The game's files come only from your own copy", calm = true)
            }
        }
    }
}

@Composable
private fun Hint(text: String, calm: Boolean = false) = Text(text, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = if (calm) MaterialTheme.colorScheme.onSurfaceVariant else AMBER, style = MaterialTheme.typography.bodySmall)

/** Whether one of the two halves is there. */
@Composable
private fun State(title: String, value: String, good: Boolean) = Row(
    // Something to stop at, so that a controller can move the page.
    Modifier.fillMaxWidth().choice(RoundedCornerShape(14.dp), 1.01f) {}.background((if (good) GREEN else Color.White).copy(alpha = if (good) 0.12f else 0.05f)).heightIn(min = 44.dp).padding(horizontal = 14.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Text(if (good) "✓" else "○", color = if (good) GREEN else Color.White.copy(alpha = 0.5f), fontWeight = FontWeight.Bold)
    Text(title, color = Color.White, fontWeight = FontWeight.SemiBold)
    Text(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.StartEllipsis, style = MaterialTheme.typography.bodySmall)
}

/** What is chosen for getting a game's files to a port. */
private class Fill(val port: PortCatalog.Port, val need: PortCatalog.DataNeed?) {
    val os = need?.os ?: "windows"
    private val store = PortCatalog.storeOnly(port, need)
    private val usable = Ports.found[port.id].orEmpty().map { it.copy }.filter { store == null || it.store == store }
    // What the stores here install is made for Windows.
    val sources: List<From> = (if (need?.os == null) usable.filter { it.folder != null }.map { From.Here(it) } else emptyList()) +
        usable.mapNotNull { it.owned }.filter { Ports.loads(it) && (os == "windows" || it.store == StoreId.STEAM) }.map { From.Shop(it) }
    var from by mutableStateOf(sources.firstOrNull())
    private val own = need?.path?.let { PortData.defaultTarget(port, need) }?.takeIf { runCatching { PortData.canWrite(it) }.getOrDefault(false) }
    val zips = need == null || need.zipOk
    val tos = listOfNotNull(To.APP.takeIf { own != null }, To.NEW, To.ZIP.takeIf { zips }, To.OTHER)
    var to by mutableStateOf(if (own != null) To.APP else if (need?.wantsZip == true && zips) To.ZIP else To.NEW)
    var other by mutableStateOf<File?>(null)
    var move by mutableStateOf(false)
    var branch by mutableStateOf<String?>(null)
    var branches by mutableStateOf<List<Ports.Branch>>(emptyList())
    var offer by mutableStateOf<Offer?>(null)
    var problem by mutableStateOf<String?>(null)
    /** What the files are in a folder, in the app's own one, and about as an archive; null until it is known. */
    private var folder by mutableStateOf<Long?>(null)
    private var inApp by mutableStateOf<Long?>(null)
    private var zipped by mutableStateOf<Long?>(null)
    fun bytes(t: To): Long? = if (from is From.Shop) offer?.disk() else when (t) { To.ZIP -> zipped; To.APP -> inApp; else -> folder }
    /** Files the instructions name that this copy has; [only]: nothing but them. */
    var named by mutableStateOf<List<String>>(emptyList())
    var only by mutableStateOf(false)
    /** The part of the source that belongs into the app's own folder. */
    private var inner by mutableStateOf<File?>(null)
    /** [from] is looked through, [named] and [inner] are its own. */
    private var seen by mutableStateOf<From?>(null)
    /** With a part of it gone the Windows version would be neither here nor there. */
    val moves get() = from is From.Here && (to != To.APP || inner == null || inner == dir)
    private val staging = PortData.staging(port, PortData.storageRoot())

    val shape get() = if (to == To.ZIP && from !is From.Shop) PortData.Shape.ZIP else PortData.Shape.FOLDER
    val target: File? get() = when (to) { To.APP -> own; To.NEW, To.ZIP -> staging; To.OTHER -> other }
    val says get() = if (shape == PortData.Shape.ZIP) staging.path + ".zip" else target?.path
    private val dir get() = when (val f = from) { is From.Here -> f.copy.folder; is From.Folder -> f.dir; else -> null }
    /** What the copy starts from. */
    private val source get() = dir?.let { if (to == To.APP) inner ?: it else it }
    val ready get() = target != null && (dir != null || from is From.Shop && offer != null)
    val word: String get() = Words.of(if (from is From.Shop) "Download" else if (move && moves) "Move files" else "Copy files") + ((if (from is From.Shop) offer?.net()?.let { Words.of(size(it)) } else null) ?: said(to)).let { if (it != null) " · $it" else "" }
    /** The size at [t], an archive's with "about". */
    fun said(t: To): String? = bytes(t)?.takeIf { it > 0 }?.let { b -> Words.of(size(b)).let { if (t == To.ZIP && from !is From.Shop) Words.of("about {}", it) else it } }
    /** The app asks the user where the files at [at] are. */
    fun asks(at: String) = need == null || need.delivery == PortCatalog.Delivery.IN_APP_PICKER || at.startsWith(staging.parent.orEmpty())

    fun go() {
        val t = target ?: return
        when (val f = from) {
            is From.Shop -> Ports.download(port, need, f.owned, offer ?: return, os, branch ?: "public", t)
            else -> Ports.copy(port, need, source ?: return, t, shape, if (only) named else emptyList(), move && moves)
        }
    }

    @Composable
    fun Watch() {
        LaunchedEffect(from) {
            offer = null; problem = null; seen = null; named = emptyList(); only = false; inner = null
            if (from !is From.Here) move = false
            when (val f = from) {
                is From.Shop -> { if (to == To.ZIP) to = To.NEW; withContext(Dispatchers.IO) { runCatching { Ports.branches(f.owned, os) } }.onSuccess { b -> branches = b; branch = Ports.branchFor(need?.text.orEmpty() + "\n" + port.description, b) ?: "public" }.onFailure { problem = it.message ?: "No connection" } }
                null -> {}
                else -> dir?.let { d -> withContext(Dispatchers.IO) { inner = own?.let { PortData.part(d, it) }; if (need?.fileName == null && need?.path == null) PortData.present(d, need?.names.orEmpty()) else emptyList() }.let { n -> named = n; seen = f } }
            }
        }
        LaunchedEffect(seen, only) {
            folder = null; inApp = null; zipped = null
            val d = dir?.takeIf { seen == from } ?: return@LaunchedEffect
            val names = if (only) named else emptyList()
            withContext(Dispatchers.IO) {
                fun files(at: File) = runCatching { PortData.files(PortData.plan(port, need, at, staging, PortData.Shape.FOLDER, names)) { isActive } }.getOrNull()
                val all = files(d)
                val sum = all?.sumOf { it.size }
                val own = inner?.takeIf { it != d }?.let { i -> files(i)?.sumOf { it.size } } ?: sum
                ensureActive()
                folder = sum; inApp = own
                if (zips && all != null) runCatching { PortData.zipped(all) { isActive } }.getOrNull()?.let { ensureActive(); zipped = it }
            }
        }
        LaunchedEffect(from, branch) {
            val f = from as? From.Shop ?: return@LaunchedEffect
            val b = branch ?: return@LaunchedEffect
            offer = null; problem = null
            withContext(Dispatchers.IO) { runCatching { Ports.offer(f.owned, os, b) } }.onSuccess { offer = it }.onFailure { problem = it.message ?: "No connection" }
        }
    }

    /** The sizes at the place that is chosen, and what is left there. */
    @Composable
    fun Rooms() {
        val b = bytes(to) ?: return
        val at = target ?: return
        val zip = shape == PortData.Shape.ZIP
        val (source, moved, some) = Triple(source, move && moves, if (only) named else emptyList())
        val whole = folder ?: b
        val (free, stays, left) = looked(at, b, whole, zip, Ports.jobs.size, source, moved, some) {
            // A copy that was stopped needs only the room for what is still to come.
            val left = source?.let { s -> runCatching { Ports.plan(port, need, s, at, shape, some, moved).let { PortData.needs(it, PortData.files(it), b.takeIf { zip }) } }.getOrNull() }
            Triple(Downloads.free(at), moved && source != null && PortData.oneRoom(source, at), left ?: if (zip) PortData.spare(b, whole) else b)
        } ?: return
        // What is moved within one storage takes no more there than it does now, and as an archive what it was is free again.
        if (zip) Room(null, b, free, true, left, (if (left == 0L) b else 0) + if (stays) whole else 0)
        else if (!stays) Room(if (from is From.Shop) offer?.net() else null, b, free, need = left, back = b - left)
    }
}

@Composable
private fun FillLines(f: Fill, onFrom: () -> Unit, onTo: () -> Unit, done: Boolean, files: (() -> Unit) -> Unit) {
    val own = (f.from as? From.Folder)?.let { listOf(it) }.orEmpty()
    Pick("From", (f.sources + own).map { Option(it.name, it as From?) }, f.from, value = f.from?.name ?: "Folder with the game", buttons = listOf("Folder" to { files(onFrom) })) { f.from = it }
    if (f.from is From.Shop && f.branches.size > 1) Pick("Version", f.branches.map { b -> Option(if (b.name == "public") "Newest" else b.name, b.name, b.description.take(28).ifEmpty { null }) }, f.branch) { f.branch = it }
    Pick("To", f.tos.filter { it != To.ZIP || f.from !is From.Shop }.map { Option(it.title, it, f.said(it)) }, f.to, note = f.says) { if (it == To.OTHER) files(onTo) else f.to = it }
    f.Rooms()
    if (f.from is From.Here || f.from is From.Folder) {
        if (f.named.isNotEmpty()) Pick("What", listOf(Option("The whole game", false), Option("Only the files it names", true)), f.only) { f.only = it }
        if (f.moves) Pick("How", listOf(Option("Copy", false), Option("Move", true)), f.move) { f.move = it }
        if (f.move && f.moves) Hint("The Windows version is taken out of DirectGames. Its saves stay as a backup")
    }
    f.problem?.let { Text(it, Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
    // Once more, for another place or after an update of the game.
    if (done) Line(f.word) { if (f.ready) files { f.go() } }
}

/** What the port can do, as far as its makers say, and what DirectGames does for it. */
@Composable
private fun Works(port: PortCatalog.Port, build: PortCatalog.Apk?, inst: PortApk.Installed?, needs: List<PortCatalog.DataNeed?>, version: Int, onFolder: () -> Unit, files: (() -> Unit) -> Unit, onChange: () -> Unit) {
    val said by produceState(PortSupport.known(port, build?.repo), port.id, build?.repo) { value = withContext(Dispatchers.IO) { runCatching { PortSupport.look(port, build?.repo) }.getOrDefault(value) } }
    @Composable fun row(title: String, value: String, good: Boolean?) = Row(Modifier.fillMaxWidth().choice(RoundedCornerShape(12.dp), 1.01f) {}.background(Color.White.copy(alpha = 0.05f)).heightIn(min = 40.dp).padding(horizontal = 14.dp, vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(when (good) { true -> "✓"; false -> "✕"; null -> "?" }, Modifier.width(14.dp), color = when (good) { true -> GREEN; false -> Color(0xFFFF8A8A); null -> Color.White.copy(alpha = 0.45f) }, fontWeight = FontWeight.Bold)
        Text(title, Modifier.weight(1f), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
    }
    @Composable fun head(text: String) = Text(text, Modifier.padding(start = 6.dp, top = 6.dp), color = Cyan, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
    head("In the app itself")
    for (t in PortSupport.Thing.entries) said[t].let { row(t.title, when (it) { true -> "Yes"; false -> "No"; null -> "Not mentioned" }, it) }
    Hint("Read from what its makers write", calm = true)
    head("With DirectGames")
    row("Install and update", "Yes", true)
    row("Start", "Yes", true)
    val shops = Ports.found[port.id].orEmpty().mapNotNull { it.copy.owned }.filter { Ports.loads(it) && (needs.firstOrNull()?.os == null || it.store == StoreId.STEAM) }.map { it.store.short }.distinct()
    row("Game files", if (shops.isNotEmpty()) shops.joinToString() else "From a folder", true)
    // ---- Steam's cloud, for ports that have none of their own
    val steam = remember(port.id, version, Ports.found) { PortSaves.app(port) }
    val s = remember(port.id, version) { PortSaves.state(port.id) }
    if (steam == null) { row("Cloud saves", "Only for games owned at Steam", false); return }
    val shared = needs.any { it?.delivery == PortCatalog.Delivery.SHARED_FOLDER }
    row("Cloud saves", if (s.possible == true) "Yes" else if (s.folder == null && (s.possible == false || !shared)) "Needs the save folder" else if (s.possible == false) "Not with this game" else "Not tried yet", s.possible?.takeIf { it })
    if (said[PortSupport.Thing.CLOUD] == true) Hint("The app has cloud saves of its own. Use those instead")
    Line("Save folder", s.folder?.substringAfterLast('/') ?: "None", note = s.folder) { files(onFolder) }
    if (inst != null && (s.folder != null || shared)) {
        Line("Sync with the cloud", if (s.on) "On" else "Off") { PortSaves.switch(port, inst.pkg, !s.on); onChange(); if (!s.on) PortPlay.sync(port.id, port, onChange) }
        if (s.on) Line("Sync now", if (PortPlay.syncing) "Working" else if (s.at > 0) day(s.at) else null) { if (!PortPlay.syncing) PortPlay.sync(port.id, port, onChange) }
        if (s.both) Hint("Both sides have changed. Sync now to choose")
        s.problem?.let { Text(it, Modifier.padding(horizontal = 8.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
        Hint("Saves of the app may not fit the PC version. A backup is made first")
    }
}

/** Starting ports, with Steam's cloud before and after where the user wants it. */
internal object PortPlay {
    private class Asked(val here: Long, val there: Long, val answer: CompletableFuture<CloudSaves.Side>)
    private var asked by mutableStateOf<Asked?>(null)
    var syncing by mutableStateOf(false); private set
    /** The port that was opened from here; its saves go up when the user is back. */
    private var out: String? = null

    /** Something that waits for Android's switch. */
    private var waiting: Pair<() -> Boolean, () -> Unit>? = null
    fun then(granted: () -> Boolean, ask: () -> Unit, run: () -> Unit) { waiting = granted to run; ask() }

    fun back() {
        waiting?.let { (granted, run) -> waiting = null; if (granted()) run() }
        out?.let { p -> out = null; sync(p) }
    }

    /** [port]: looks first where its files are now. */
    fun sync(id: String, port: PortCatalog.Port? = null, then: () -> Unit = {}) {
        if (syncing) return
        syncing = true
        thread(name = "port saves") {
            port?.let { runCatching { PortSaves.note(it) } }
            PortSaves.sync(id) { h, t -> val a = Asked(h, t, CompletableFuture()); asked = a; try { a.answer.get() } finally { asked = null } }
            syncing = false
            android.os.Handler(android.os.Looper.getMainLooper()).post(then)
        }
    }

    private lateinit var app: android.content.Context
    fun init(c: android.content.Context) { app = c.applicationContext }

    fun start(name: String, pkg: String) {
        fun go() {
            if (!PortApk.open(app, pkg)) Toast.makeText(app, Words.of("{} is no longer installed", name), Toast.LENGTH_LONG).show()
            else Library.load().firstOrNull { it.app == pkg }?.let { g -> Library.change(g.id) { it.copy(lastPlayed = System.currentTimeMillis()) } }
        }
        val id = PortSaves.of(pkg)
        if (id == null) go() else sync(id) { out = id; go() }
    }

    @Composable
    fun Question() {
        val q = asked ?: return
        val newer = q.here >= q.there
        Sheet("Which saves?", { q.answer.complete(CloudSaves.Side.NEITHER) }) {
            Line("This device", day(q.here), chosen = newer) { q.answer.complete(CloudSaves.Side.HERE) }
            Line("Cloud", day(q.there), chosen = !newer) { q.answer.complete(CloudSaves.Side.CLOUD) }
            Line("Decide later") { q.answer.complete(CloudSaves.Side.NEITHER) }
        }
    }
}
